package com.ytstyle.bili.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ytstyle.bili.data.auth.PasswordCrypto
import com.ytstyle.bili.data.log.AppLog
import com.ytstyle.bili.data.net.Geetest
import com.ytstyle.bili.data.repo.BiliRepository
import com.ytstyle.bili.data.repo.Result
import com.ytstyle.bili.data.session.AccountStore
import com.ytstyle.bili.data.session.SessionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The four ways to sign in, mirroring the official clients and PiliPlus.
 *
 * QR and Cookie are deliberately first-class rather than fallbacks: they need
 * no captcha at all, so they keep working when the Geetest challenge cannot be
 * presented.
 */
enum class LoginMethod(val label: String) {
    Password("密码"),
    Sms("短信"),
    Qr("扫码"),
    Cookie("Cookie"),
}

/** Progress of the QR handshake. */
enum class QrStatus { Idle, Loading, Waiting, Scanned, Expired }

/** Where the credential flow currently is. */
enum class LoginStage {
    Credentials,
    Captcha,
    AwaitingSmsCode,
    Submitting,
    Done,
}

/** What to do once the captcha is solved. */
private enum class CaptchaPurpose { PasswordLogin, SendSms }

data class LoginUiState(
    val method: LoginMethod = LoginMethod.Qr,

    // password
    val username: String = "",
    val password: String = "",

    // sms
    val tel: String = "",
    val smsCode: String = "",
    val countryCode: Int = 86,
    val resendCountdown: Int = 0,

    // qr
    val qrUrl: String = "",
    val qrStatus: QrStatus = QrStatus.Idle,

    // cookie
    val manualCookie: String = "",

    val stage: LoginStage = LoginStage.Credentials,
    val geetest: Geetest? = null,
    val captchaToken: String = "",
    val error: String? = null,
    /** Set while the challenge is being fetched or rendered. */
    val isCaptchaLoading: Boolean = false,
    /**
     * A challenge that could not be presented, shown next to a retry button.
     *
     * Kept apart from [error] on purpose: [error] belongs to the credentials
     * form, and mixing them sent the user out of the captcha stage.
     */
    val captchaError: String? = null,
    val isLoggedIn: Boolean = false,
    val oneTimeMessage: String? = null,
) {
    val canSubmit: Boolean
        get() = when (method) {
            LoginMethod.Password ->
                username.isNotBlank() && password.isNotBlank() && stage != LoginStage.Submitting

            LoginMethod.Sms -> when (stage) {
                LoginStage.Credentials -> tel.length >= 6
                LoginStage.AwaitingSmsCode -> smsCode.length >= 4
                else -> false
            }

            LoginMethod.Qr -> false

            LoginMethod.Cookie ->
                manualCookie.contains("SESSDATA=") && stage != LoginStage.Submitting
        }
}

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val repository: BiliRepository,
    private val session: SessionStore,
    /** Remembers the login so the account stays switchable-to later. */
    private val accountStore: AccountStore,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    private var captchaPurpose = CaptchaPurpose.PasswordLogin
    private var captchaValidate: String = ""
    private var captchaSeccode: String = ""
    private var qrJob: Job? = null

    /** Fires when the challenge never reports ready; see [CAPTCHA_TIMEOUT_MS]. */
    private var captchaTimeoutJob: Job? = null

    /**
     * `captcha_key` handed back by `sms/send`. The login request must echo it,
     * otherwise Bilibili cannot tie the code to the request that asked for it
     * and answers `-400 参数错误`. Not storing it was one of the two reasons
     * SMS login always failed.
     */
    private var smsCaptchaKey: String = ""

    /** Bilibili's reset page; opened in the browser as it is a multi-step flow. */
    val forgotPasswordUrl = "https://passport.bilibili.com/resetpwd"

    init {
        // QR is the default because it needs no captcha and cannot be defeated
        // by a broken challenge.
        startQr()
    }

    override fun onCleared() {
        qrJob?.cancel()
        super.onCleared()
    }

    fun onMethodChange(method: LoginMethod) {
        if (method == _state.value.method) return
        qrJob?.cancel()
        _state.update {
            it.copy(
                method = method,
                stage = LoginStage.Credentials,
                geetest = null,
                error = null,
                qrStatus = QrStatus.Idle,
            )
        }
        if (method == LoginMethod.Qr) startQr()
    }

    fun onUsernameChange(value: String) =
        _state.update { it.copy(username = value.trim(), error = null) }

    fun onPasswordChange(value: String) =
        _state.update { it.copy(password = value, error = null) }

    fun onTelChange(value: String) =
        _state.update { it.copy(tel = value.filter { c -> c.isDigit() }, error = null) }

    fun onSmsCodeChange(value: String) =
        _state.update { it.copy(smsCode = value.filter { c -> c.isDigit() }, error = null) }

    fun onCookieChange(value: String) =
        _state.update { it.copy(manualCookie = value.trim(), error = null) }

    // ---- QR ----

    /**
     * Requests a QR code and polls until it is scanned or expires.
     *
     * On success Bilibili sets the session cookies on the *poll response*, so
     * they are drained from the response interceptor rather than the body.
     */
    fun startQr() {
        qrJob?.cancel()
        _state.update {
            it.copy(qrStatus = QrStatus.Loading, qrUrl = "", error = null)
        }

        qrJob = viewModelScope.launch {
            when (val generated = repository.qrGenerate()) {
                is Result.Err -> _state.update {
                    it.copy(qrStatus = QrStatus.Expired, error = generated.message)
                }

                is Result.Ok -> {
                    val (url, key) = generated.value
                    _state.update { it.copy(qrUrl = url, qrStatus = QrStatus.Waiting) }

                    var attempts = 0
                    while (isActive && attempts < QR_MAX_POLLS) {
                        attempts++
                        delay(QR_POLL_INTERVAL_MS)

                        val poll = repository.qrPoll(key)
                        if (poll is Result.Err) {
                            _state.update {
                                it.copy(qrStatus = QrStatus.Expired, error = poll.message)
                            }
                            return@launch
                        }

                        when ((poll as Result.Ok).value.code) {
                            0 -> {
                                val cookie = repository.captureCookiesFromLastResponse()
                                if (cookie.isNullOrEmpty()) {
                                    _state.update {
                                        it.copy(
                                            qrStatus = QrStatus.Expired,
                                            error = "扫码成功但未取得会话 Cookie，请刷新重试",
                                        )
                                    }
                                    return@launch
                                }
                                session.save(cookie)
                                confirmSession()
                                return@launch
                            }
                            86090 -> _state.update { it.copy(qrStatus = QrStatus.Scanned) }
                            86038 -> {
                                _state.update { it.copy(qrStatus = QrStatus.Expired) }
                                return@launch
                            }
                            else -> Unit
                        }
                    }
                    _state.update { it.copy(qrStatus = QrStatus.Expired) }
                }
            }
        }
    }

    // ---- Cookie ----

    /**
     * Accepts a cookie header copied from a browser.
     *
     * `SESSDATA` is the only strictly required field; `bili_jct` is needed for
     * write actions, so it is reported when missing instead of failing later on
     * the first like or comment.
     */
    fun submitCookie() {
        val raw = _state.value.manualCookie
        if (!raw.contains("SESSDATA=")) {
            _state.update { it.copy(error = "Cookie 中缺少 SESSDATA") }
            return
        }
        _state.update { it.copy(stage = LoginStage.Submitting, error = null) }

        viewModelScope.launch {
            session.save(raw)
            when (val nav = repository.nav()) {
                is Result.Ok -> {
                    if (!nav.value.isLogin) {
                        session.clear()
                        _state.update {
                            it.copy(stage = LoginStage.Credentials, error = "Cookie 无效或已过期")
                        }
                        return@launch
                    }
                    session.saveProfile(nav.value.uname, nav.value.face)
                    accountStore.remember(raw, nav.value.uname, nav.value.face)
                    val missingCsrf = !raw.contains("bili_jct=")
                    _state.update {
                        it.copy(
                            stage = LoginStage.Done,
                            isLoggedIn = true,
                            manualCookie = "",
                            oneTimeMessage = if (missingCsrf) {
                                "已登录，但 Cookie 缺少 bili_jct，点赞/投币等操作会失败"
                            } else {
                                null
                            },
                        )
                    }
                }
                is Result.Err -> _state.update {
                    it.copy(stage = LoginStage.Credentials, error = nav.message)
                }
            }
        }
    }

    // ---- password / sms ----

    fun startPasswordLogin() {
        if (!_state.value.canSubmit) return
        captchaPurpose = CaptchaPurpose.PasswordLogin
        _state.update { it.copy(stage = LoginStage.Submitting, error = null) }
        fetchCaptchaThenContinue()
    }

    fun startSmsSend() {
        if (_state.value.tel.length < 6) {
            _state.update { it.copy(error = "请输入手机号") }
            return
        }
        captchaPurpose = CaptchaPurpose.SendSms
        _state.update { it.copy(stage = LoginStage.Submitting, error = null) }
        fetchCaptchaThenContinue()
    }

    fun submitSmsCode() {
        val current = _state.value
        if (current.smsCode.length < 4) return
        _state.update { it.copy(stage = LoginStage.Submitting, error = null) }

        viewModelScope.launch {
            when (
                val result = repository.smsLogin(
                    tel = current.tel,
                    cid = biliCountryId(current.countryCode),
                    code = current.smsCode,
                    captchaKey = smsCaptchaKey,
                    token = current.captchaToken,
                    challenge = current.geetest?.challenge.orEmpty(),
                    validate = captchaValidate,
                    seccode = captchaSeccode,
                )
            ) {
                is Result.Err -> failWith(result.message)
                is Result.Ok -> handleLoginStatus(
                    result.value.status,
                    result.value.message,
                    result.value.url,
                )
            }
        }
    }

    private fun fetchCaptchaThenContinue() {
        viewModelScope.launch {
            // A Geetest `validate`/`seccode` pair is single-use. Carrying the
            // previous attempt's values into the next request makes Bilibili
            // answer "验证码错误" even though the user just solved a fresh one.
            captchaValidate = ""
            captchaSeccode = ""
            when (val result = repository.loginCaptcha()) {
                is Result.Ok -> {
                    val captcha = result.value
                    val geetest = captcha.geetest
                    if (geetest == null || geetest.gt.isEmpty() || geetest.challenge.isEmpty()) {
                        captchaValidate = ""
                        captchaSeccode = ""
                        _state.update { it.copy(captchaToken = captcha.token) }
                        continueAfterCaptcha(captcha.token)
                    } else {
                        // Logged so the challenge id can be matched against what
                        // the WebView later reports.
                        AppLog.i("login", "geetest challenge ${geetest.challenge.take(12)}… for ${_state.value.method}")
                        _state.update {
                            it.copy(
                                stage = LoginStage.Captcha,
                                geetest = geetest,
                                captchaToken = captcha.token,
                                isCaptchaLoading = true,
                                captchaError = null,
                            )
                        }
                        // Sub-resource failures are deliberately no longer fatal,
                        // so nothing else would ever tell the user that the
                        // challenge is not coming. This is that backstop.
                        captchaTimeoutJob?.cancel()
                        captchaTimeoutJob = viewModelScope.launch {
                            delay(CAPTCHA_TIMEOUT_MS)
                            val current = _state.value
                            if (current.isCaptchaLoading && current.stage == LoginStage.Captcha) {
                                onCaptchaFailed("验证码在 ${CAPTCHA_TIMEOUT_MS / 1000} 秒内没有加载出来")
                            }
                        }
                    }
                }
                is Result.Err -> {
                    // The captcha endpoint itself failing is the common reason
                    // password login is unusable; point at the paths that do
                    // not need a challenge.
                    failWith("${result.message}（可改用扫码或 Cookie 登录）")
                }
            }
        }
    }

    fun onCaptchaSolved(validate: String, seccode: String) {
        // A second success callback must not submit again: the validate pair is
        // single-use, so the duplicate would come back as -105 after the first
        // request already sent the SMS.
        if (_state.value.stage != LoginStage.Captcha) return
        captchaTimeoutJob?.cancel()
        captchaValidate = validate
        captchaSeccode = seccode
        if (validate.isBlank()) {
            onCaptchaFailed("安全验证没有返回结果，请重试")
            return
        }
        // Lengths only: enough to tell an empty bridge callback from a rejected
        // one without putting a captcha token into a shareable log.
        AppLog.w(
            "login",
            "captcha solved: validateLen=${validate.length} seccodeLen=${seccode.length} " +
                "challenge=${_state.value.geetest?.challenge.orEmpty().take(8)} " +
                "tokenLen=${_state.value.captchaToken.length}",
        )
        _state.update { it.copy(stage = LoginStage.Submitting) }
        continueAfterCaptcha(_state.value.captchaToken)
    }

    /**
     * Called when the challenge genuinely could not be presented.
     *
     * The state stays on [LoginStage.Captcha] rather than falling back to the
     * credentials form: the username and password are still in the state, so
     * dropping out of the stage only forces the user to press the button again
     * and re-answer a *new* challenge. Staying put lets them retry in place.
     */
    fun onCaptchaFailed(message: String) {
        AppLog.w("login", "captcha failed: $message (method=${_state.value.method})")
        _state.update { it.copy(captchaError = message, isCaptchaLoading = false) }
    }

    /** The challenge is on screen; the waiting state can end. */
    fun onCaptchaReady() {
        captchaTimeoutJob?.cancel()
        _state.update { it.copy(captchaError = null, isCaptchaLoading = false) }
    }

    /**
     * Fetches a fresh challenge and tries again.
     *
     * A Geetest challenge is single-use, so a retry must ask Bilibili for a new
     * one rather than reloading the old page.
     */
    fun retryCaptcha() {
        captchaTimeoutJob?.cancel()
        _state.update { it.copy(captchaError = null, isCaptchaLoading = true) }
        fetchCaptchaThenContinue()
    }

    private fun continueAfterCaptcha(token: String) {
        when (captchaPurpose) {
            CaptchaPurpose.PasswordLogin -> performPasswordLogin(token)
            CaptchaPurpose.SendSms -> performSmsSend(token)
        }
    }

    fun cancelCaptcha() {
        captchaValidate = ""
        captchaSeccode = ""
        _state.update {
            it.copy(
                stage = LoginStage.Credentials,
                geetest = null,
                captchaToken = "",
                oneTimeMessage = "已取消验证码",
            )
        }
    }

    private fun performSmsSend(token: String) {
        val current = _state.value
        val validate = captchaValidate
        val seccode = seccodeFor(validate, captchaSeccode)
        AppLog.w(
            "login",
            "sms/send cid=${biliCountryId(current.countryCode)} " +
                "telLen=${current.tel.length} tokenLen=${token.length} " +
                "challenge=${current.geetest?.challenge.orEmpty().take(8)} " +
                "validateLen=${validate.length} seccodeLen=${seccode.length}",
        )
        viewModelScope.launch {
            when (
                val result = repository.smsSend(
                    tel = current.tel,
                    cid = biliCountryId(current.countryCode),
                    token = token,
                    challenge = current.geetest?.challenge.orEmpty(),
                    validate = validate,
                    seccode = seccode,
                )
            ) {
                is Result.Ok -> {
                    // Echoed back on the login request; without it the login
                    // POST is rejected as a malformed request.
                    smsCaptchaKey = result.value.captchaKey
                    _state.update {
                        it.copy(
                            stage = LoginStage.AwaitingSmsCode,
                            oneTimeMessage = "验证码已发送，请查收短信",
                            resendCountdown = RESEND_SECONDS,
                        )
                    }
                    startResendCountdown()
                }
                is Result.Err -> failWith(result.message)
            }
        }
    }

    private fun startResendCountdown() {
        viewModelScope.launch {
            while (_state.value.resendCountdown > 0) {
                delay(1000)
                _state.update { it.copy(resendCountdown = (it.resendCountdown - 1).coerceAtLeast(0)) }
            }
        }
    }

    private fun performPasswordLogin(token: String) {
        val current = _state.value
        viewModelScope.launch {
            val keyResult = repository.loginKey()
            if (keyResult is Result.Err) {
                failWith(keyResult.message)
                return@launch
            }
            val loginKey = (keyResult as Result.Ok).value

            val encrypted = try {
                PasswordCrypto.encrypt(loginKey.key, loginKey.hash, current.password)
            } catch (e: Exception) {
                failWith("密码加密失败：${e.message ?: "公钥无效"}")
                return@launch
            }

            when (
                val result = repository.passwordLogin(
                    username = current.username,
                    encryptedPassword = encrypted,
                    token = token,
                    challenge = current.geetest?.challenge.orEmpty(),
                    validate = captchaValidate,
                    seccode = seccodeFor(captchaValidate, captchaSeccode),
                )
            ) {
                is Result.Err -> failWith(result.message)
                is Result.Ok -> handleLoginStatus(
                    result.value.status,
                    result.value.message,
                    result.value.url,
                )
            }
        }
    }

    private suspend fun handleLoginStatus(status: Int, message: String, url: String) {
        when (status) {
            0 -> {
                val cookie = repository.captureCookiesFromLastResponse()
                if (cookie.isNullOrEmpty()) {
                    failWith("登录成功但未取得会话 Cookie，请重试")
                    return
                }
                session.save(cookie)
                confirmSession()
            }

            2 -> _state.update {
                it.copy(
                    stage = LoginStage.Credentials,
                    error = "该账号需要额外验证（通常是短信或设备确认），本客户端无法完成此步骤。" +
                        if (url.isNotEmpty()) " 验证地址：$url" else "",
                )
            }

            else -> failWith(message.ifBlank { "登录失败（status=$status）" })
        }
    }

    /**
     * Confirms the freshly stored session.
     *
     * The session cookies are the thing that actually logs the user in, and they
     * are already saved by this point. A failure to *read* the profile is
     * therefore a warning, not a login failure — treating it as fatal is what
     * turned a cosmetic parsing problem (`nav.vip_label` changing shape) into
     * "登录失败" while the account was in fact signed in.
     */
    private suspend fun confirmSession() {
        // Remember the cookie before anything else: the account has to stay
        // switchable-to even if reading its profile fails right after.
        val storedCookie = session.currentCookie()
        if (storedCookie.isNotEmpty()) accountStore.remember(storedCookie)

        when (val nav = repository.nav()) {
            is Result.Ok -> {
                session.saveProfile(nav.value.uname, nav.value.face)
                accountStore.remember(storedCookie, nav.value.uname, nav.value.face)
                _state.update {
                    it.copy(
                        stage = LoginStage.Done,
                        isLoggedIn = true,
                        // Drop credentials immediately.
                        password = "",
                        smsCode = "",
                    )
                }
            }
            is Result.Err -> _state.update {
                it.copy(
                    stage = LoginStage.Done,
                    isLoggedIn = true,
                    password = "",
                    smsCode = "",
                    oneTimeMessage = "已登录，但读取账号信息失败：${nav.message}",
                )
            }
        }
    }

    private fun failWith(message: String) {
        // Login failures are the hardest to diagnose from a screenshot because
        // the same "参数错误" covers several causes; the code goes to the log.
        AppLog.w("login", "failed: $message (method=${_state.value.method})")
        _state.update {
            it.copy(
                stage = if (it.method == LoginMethod.Sms && it.smsCode.isNotEmpty()) {
                    LoginStage.AwaitingSmsCode
                } else {
                    LoginStage.Credentials
                },
                error = message,
            )
        }
    }

    fun dismissMessage() = _state.update { it.copy(oneTimeMessage = null) }

    private companion object {
        const val RESEND_SECONDS = 60
        const val QR_POLL_INTERVAL_MS = 2_000L
        const val QR_MAX_POLLS = 90

        /**
         * How long to wait for the challenge to appear.
         *
         * Geetest's page pulls resources from several hosts and some are blocked
         * by the browser; when it does manage to load, `onReady` fires within a
         * couple of seconds. Twenty seconds is long enough for a slow network
         * and short enough that a stuck screen is not mistaken for a hang.
         */
        const val CAPTCHA_TIMEOUT_MS = 20_000L
    }
}

/**
 * The `cid` these endpoints want is the **dialling prefix** (`country_id` in
 * `/web/generic/country/list`), not the list `id`.
 *
 * Sending the list id was what made `/sms/send` answer `86005 手机号格式错误`
 * after the captcha had already been accepted: China mainland is `id = 1` and
 * `country_id = "86"`, so `cid = 1` was read as the +1 (US/Canada) region and
 * an 11-digit mainland number failed its format check. The current web front
 * end and the maintained clients all post the prefix itself.
 *
 * The value is passed through unchanged, and the mapping lives here rather than
 * at the call sites so a future server-side change is a one-line fix.
 */
private fun biliCountryId(dialCode: Int): Int = dialCode

/**
 * The `seccode` Bilibili expects.
 *
 * Geetest v3 reports `geetest_seccode` as `validate|jordan`; the click-captcha
 * build used here does not always populate that field, and sending only
 * `validate` makes `/sms/send` answer `-105 验证码错误`. Deriving it from
 * `validate` is exactly what the front-end would have produced.
 */
private fun seccodeFor(validate: String, seccode: String): String =
    seccode.ifBlank { if (validate.isBlank()) "" else "$validate|jordan" }
