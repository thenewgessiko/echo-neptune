package dev.brahmkshatriya.echo.ui.extensions.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.models.ExtensionType
import dev.brahmkshatriya.echo.common.models.Message
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extensions.ExtensionLoader
import dev.brahmkshatriya.echo.extensions.CoreLoginBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.brahmkshatriya.echo.extensions.ExtensionUtils.get
import dev.brahmkshatriya.echo.extensions.ExtensionUtils.getAs
import dev.brahmkshatriya.echo.extensions.ExtensionUtils.getExtensionFlow
import dev.brahmkshatriya.echo.extensions.db.models.UserEntity.Companion.toCurrentUser
import dev.brahmkshatriya.echo.extensions.db.models.UserEntity.Companion.toEntity
import dev.brahmkshatriya.echo.extensions.exceptions.AppException.Companion.toAppException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted.Companion.Eagerly
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LoginViewModel(
    val extensionLoader: ExtensionLoader,
    val extensionType: ExtensionType,
    val extensionId: String? = null,
) : ViewModel() {
    val extension = extensionLoader.getFlow(extensionType).getExtensionFlow(extensionId)
        .stateIn(viewModelScope, Eagerly, null)

    private val app = extensionLoader.app
    val messageFlow = app.messageFlow
    private val userDao = extensionLoader.db.userDao()
    val loading = MutableStateFlow(true)
    val loadingOver = MutableSharedFlow<Unit>()
    val addFragmentFlow = MutableSharedFlow<FragmentType>(replay = 1)
    private var started = false
    private var cleared = false
    private var coreSession: CoreLoginBridge.Session? = null
    private var coreMode = false
    internal val coreStatus = MutableStateFlow<CoreLoginBridge.Status?>(null)
    val loginClient: LoginClient? get() = coreSession?.client ?: if (coreMode) null else extension.value?.instance?.value as? LoginClient

    sealed class FragmentType {
        data object CoreAccounts : FragmentType()
        data object Selector : FragmentType()
        data object WebView : FragmentType()
        data class CustomInput(val index: Int?) : FragmentType()
    }

    private suspend fun loginNotSupported(extName: String?) {
        val login = app.context.getString(R.string.login)
        val message =
            app.context.getString(R.string.x_is_not_supported_in_x, login, extName.toString())
        messageFlow.emit(Message(message))
        loadingOver.emit(Unit)
    }

    fun changeFragment(type: FragmentType) = viewModelScope.launch {
        addFragmentFlow.emit(type)
    }

    private suspend fun afterLogin(
        result: Result<List<User>>
    ) {
        if (coreMode) {
            val session = coreSession ?: return
            val success = runCatching { CoreLoginBridge.commit(extensionLoader, session, result.getOrThrow()) }.isSuccess
            if (!success) {
                runCatching { CoreLoginBridge.cancel(session) }
                messageFlow.emit(Message(app.context.getString(R.string.neptune_core_login_failed)))
            }
            coreSession = null
            inputs.clear()
            loading.value = false
            loadingOver.emit(Unit)
            return
        }
        val users = result.getOrElse {
            app.throwFlow.emit(it)
            loading.value = false
            loadingOver.emit(Unit)
            return@afterLogin
        }
        if (users.isEmpty()) {
            app.messageFlow.emit(Message(app.context.getString(R.string.no_user_found)))
        } else {
            val entities = users.map { it.toEntity(extensionType, extensionId!!) }
            userDao.insertUsers(entities)
            val user = entities.first()
            userDao.setCurrentUser(user.toCurrentUser())
        }
        loading.value = false
        loadingOver.emit(Unit)
    }

    fun onWebViewStop(
        result: Result<List<User>>,
    ) = viewModelScope.launch {
        val extension = extension.first { it != null }!!
        val users = runCatching { result.getOrElse { throw it.toAppException(extension) } }
        afterLogin(users)
    }

    val inputs = mutableMapOf<String, String?>()
    fun onCustomTextInputSubmit(form: LoginClient.Form) = viewModelScope.launch {
        loading.value = true
        val extension = extension.first { it != null }!!
        val users = if (coreMode) runCatching {
            val client = coreSession?.client as? LoginClient.CustomInput ?: error("Provider unavailable")
            withContext(Dispatchers.IO) { client.onLogin(form.key, inputs.toMap()) }
        } else extension.getAs<LoginClient.CustomInput, List<User>> {
            onLogin(form.key, inputs.toMap())
        }
        afterLogin(users)
    }

    private suspend fun choose(client: LoginClient?) {
        val total = withContext(Dispatchers.IO) {
            (if (client is LoginClient.WebView) 1 else 0) +
                (if (client is LoginClient.CustomInput) runCatching { client.forms.size }.getOrDefault(0) else 0)
        }
        when {
            total == 0 -> {
                coreSession?.let { runCatching { CoreLoginBridge.cancel(it) } }
                coreSession = null
                loginNotSupported(extension.value?.name)
            }
            total > 1 -> addFragmentFlow.emit(FragmentType.Selector)
            client is LoginClient.WebView -> addFragmentFlow.emit(FragmentType.WebView)
            client is LoginClient.CustomInput -> addFragmentFlow.emit(FragmentType.CustomInput(null))
            else -> loginNotSupported(extension.value?.name)
        }
    }

    fun start(provider: String?) {
        if (started) return
        started = true
        viewModelScope.launch {
            val ext = extension.first { it != null }!!
            if (CoreLoginBridge.matches(ext.type, ext.id)) {
                val status = runCatching { CoreLoginBridge.status(extensionLoader, ext) }.getOrNull()
                if (status != null) {
                    coreMode = true
                    coreStatus.value = status
                    if (provider == null || provider in status.connected || provider !in status.providers)
                        addFragmentFlow.emit(FragmentType.CoreAccounts)
                    else startProvider(provider)
                    return@launch
                }
            }
            if (provider != null) {
                loginNotSupported(ext.name)
                return@launch
            }
            val client = withContext(Dispatchers.IO) { ext.instance.value().getOrNull() as? LoginClient }
            choose(client)
        }
    }

    private suspend fun startProvider(provider: String) {
        val ext = extension.value ?: return
        loading.value = true
        val session = runCatching { CoreLoginBridge.begin(extensionLoader, ext, provider) }.getOrNull()
        if (session == null) {
            coreStatus.value = runCatching { CoreLoginBridge.status(extensionLoader, ext) }.getOrNull()
            loading.value = false
            messageFlow.emit(Message(app.context.getString(R.string.neptune_core_login_failed)))
            addFragmentFlow.emit(FragmentType.CoreAccounts)
            return
        }
        if (cleared) { runCatching { CoreLoginBridge.cancel(session) }; return }
        coreSession = session
        choose(session.client)
    }

    fun selectProvider(provider: String) = viewModelScope.launch {
        if (coreSession == null && !loading.value) startProvider(provider)
    }

    fun disconnectProvider(provider: String) = viewModelScope.launch {
        val ext = extension.value ?: return@launch
        if (coreSession != null || loading.value) return@launch
        loading.value = true
        val success = runCatching { CoreLoginBridge.disconnect(extensionLoader, ext, provider) }.getOrDefault(false)
        if (!success) messageFlow.emit(Message(app.context.getString(R.string.neptune_core_login_failed)))
        coreStatus.value = runCatching { CoreLoginBridge.status(extensionLoader, ext) }.getOrNull()
        loading.value = false
    }

    fun cancelProvider() {
        val session = coreSession ?: return
        coreSession = null
        loading.value = false
        inputs.clear()
        extensionLoader.scope.launch { runCatching { CoreLoginBridge.cancel(session) } }
    }

    override fun onCleared() {
        cleared = true
        cancelProvider()
        super.onCleared()
    }
}
