package dev.brahmkshatriya.echo.ui.extensions.login

import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.brahmkshatriya.echo.utils.ui.UiUtils.dpToPx
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import androidx.core.view.updatePaddingRelative
import com.google.android.material.color.MaterialColors
import com.google.android.material.textfield.TextInputLayout
import dev.brahmkshatriya.echo.databinding.FragmentNeptuneLoginBinding
import dev.brahmkshatriya.echo.ui.player.pressMotion
import dev.brahmkshatriya.echo.utils.ui.NeptunePageMotion
import java.lang.ref.WeakReference
import kotlin.math.roundToInt
import android.text.InputType.TYPE_CLASS_NUMBER
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_URI
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import com.google.android.material.transition.MaterialSharedAxis
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.clients.LoginClient.InputField.Type
import dev.brahmkshatriya.echo.common.models.ExtensionType
import dev.brahmkshatriya.echo.common.models.Message
import dev.brahmkshatriya.echo.databinding.FragmentExtensionLoginCustomInputBinding
import dev.brahmkshatriya.echo.databinding.FragmentExtensionLoginSelectorBinding
import dev.brahmkshatriya.echo.databinding.FragmentGenericCollapsableBinding
import dev.brahmkshatriya.echo.databinding.FragmentWebviewBinding
import dev.brahmkshatriya.echo.databinding.ItemExtensionButtonBinding
import dev.brahmkshatriya.echo.databinding.ItemInputBinding
import dev.brahmkshatriya.echo.extensions.exceptions.AppException
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyBackPressCallback
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyContentInsets
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyInsets
import dev.brahmkshatriya.echo.ui.extensions.WebViewUtils.configure
import dev.brahmkshatriya.echo.utils.ContextUtils.observe
import dev.brahmkshatriya.echo.utils.ui.AnimationUtils.setupTransition
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoCleared
import dev.brahmkshatriya.echo.utils.ui.UiUtils.configureAppBar
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.parameter.parametersOf

class LoginFragment : Fragment() {
    companion object {
        fun getBundle(extId: String, extName: String, extensionType: ExtensionType, provider: String? = null) = bundleOf(
            "coreProvider" to provider,
            "extId" to extId,
            "extName" to extName,
            "extensionType" to extensionType.name,
        )

        fun getBundle(error: AppException.LoginRequired) =
            getBundle(error.extension.id, error.extension.name, error.extension.type)


        fun FragmentGenericCollapsableBinding.bind(
            fragment: Fragment, applyInsets: Boolean = true
        ) = with(fragment) {
            setupTransition(root)
            if (applyInsets) applyInsets {
                genericFragmentContainer.applyContentInsets(it)
            }
            applyBackPressCallback()
            appBarLayout.configureAppBar { offset ->
                toolbarOutline.alpha = offset
                iconContainer.alpha = 1 - offset
            }
            toolBar.setNavigationOnClickListener {
                parentFragmentManager.popBackStack()
            }
        }

        private fun getIcon(type: Type) = when (type) {
            Type.Email -> R.drawable.ic_email
            Type.Password -> R.drawable.ic_password
            Type.Number -> R.drawable.ic_numbers
            Type.Url -> R.drawable.ic_language
            Type.Username -> R.drawable.ic_account_circle
            Type.Misc -> R.drawable.ic_input
        }
    }

    private var binding by autoCleared<FragmentNeptuneLoginBinding>()
    private var methodAnchor: WeakReference<View>? = null
    private val clientType by lazy {
        val type = requireArguments().getString("extensionType")!!
        ExtensionType.valueOf(type)
    }
    private val extId by lazy { requireArguments().getString("extId")!! }
    private val extName by lazy { requireArguments().getString("extName")!! }
    private val loginViewModel by viewModel<LoginViewModel> {
        parametersOf(clientType, extId)
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        binding = FragmentNeptuneLoginBinding.inflate(inflater, container, false)
        return binding.root
    }

    private inline fun <reified T : Fragment> add(args: Bundle? = null) {
        if (!isAdded) return
        val manager = childFragmentManager
        if (manager.isStateSaved) return
        val old = manager.findFragmentById(R.id.genericFragmentContainer)
        if (old is T && old.arguments?.getInt("formIndex", 0) == args?.getInt("formIndex", 0)) {
            loginViewModel.loading.value = false
            return
        }
        val next = T::class.java.getDeclaredConstructor().newInstance().apply {
            arguments = Bundle(args ?: Bundle())
        }
        val anchor = methodAnchor?.get()
        methodAnchor = null
        if (old != null) NeptunePageMotion.prepare(old, next, anchor)
        loginViewModel.loading.value = false
        manager.commit {
            setReorderingAllowed(true)
            if (old != null && next !is CoreAccounts) addToBackStack(null)
            replace(R.id.genericFragmentContainer, next)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setupTransition(view)
        applyBackPressCallback()
        applyInsets { insets ->
            binding.root.updatePaddingRelative(
                top = insets.top, bottom = insets.bottom,
                start = insets.start, end = insets.end
            )
        }
        binding.loginTitle.apply {
            text = getString(R.string.x_login, extName)
            background = GradientDrawable().apply {
                cornerRadius = 28f * resources.displayMetrics.density
                setColor(MaterialColors.getColor(binding.loginTitle,
                    com.google.android.material.R.attr.colorSecondaryContainer))
            }
        }
        binding.loginBack.pressMotion()
        binding.loginBack.setOnClickListener {
            if (childFragmentManager.backStackEntryCount > 0) {
                childFragmentManager.popBackStackImmediate()
                if (childFragmentManager.findFragmentById(R.id.genericFragmentContainer) is CoreAccounts)
                    loginViewModel.cancelProvider()
            } else parentFragmentManager.popBackStack()
        }

        observe(loginViewModel.loading) {
            binding.genericFragmentContainer.isVisible = !it
            binding.loading.root.isVisible = it
        }

        observe(loginViewModel.loadingOver) {
            parentFragmentManager.popBackStack()
        }

        observe(loginViewModel.addFragmentFlow) {
            when (it) {
                LoginViewModel.FragmentType.CoreAccounts -> add<CoreAccounts>(arguments)
                LoginViewModel.FragmentType.Selector -> add<Selector>(arguments)
                LoginViewModel.FragmentType.WebView -> add<WebView>(arguments)
                is LoginViewModel.FragmentType.CustomInput -> add<CustomInput>(Bundle().apply {
                    putAll(arguments)
                    putInt("formIndex", it.index ?: 0)
                })
            }
        }
        loginViewModel.start(arguments?.getString("coreProvider"))
    }

    class CoreAccounts : Fragment() {
        private val model by lazy { requireParentFragment().viewModel<LoginViewModel>().value }
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
            ScrollView(requireContext()).apply {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    val pad = 16.dpToPx(context)
                    setPadding(pad, pad, pad, pad)
                })
            }
        override fun onResume() {
            super.onResume()
            model.cancelProvider()
        }
        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            val rows = (view as ScrollView).getChildAt(0) as LinearLayout
            observe(model.coreStatus) { status ->
                rows.removeAllViews()
                if (status == null) return@observe
                fun button(name: String, detail: String, action: (() -> Unit)?) {
                    val b = MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
                    b.text = "$name  •  $detail"
                    b.isAllCaps = false
                    b.cornerRadius = 24.dpToPx(requireContext())
                    b.minHeight = 58.dpToPx(requireContext())
                    b.isEnabled = action != null
                    b.pressMotion()
                    if (action != null) b.setOnClickListener { action() }
                    rows.addView(b, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8.dpToPx(requireContext()) })
                }
                status.providers.forEach { (id, name) ->
                    val connected = id in status.connected
                    button(name, getString(if (connected) R.string.neptune_core_connected else R.string.login)) {
                        if (connected) MaterialAlertDialogBuilder(requireContext())
                            .setTitle(name)
                            .setMessage(R.string.neptune_core_disconnect_local)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.neptune_core_disconnect) { _, _ -> model.disconnectProvider(id) }
                            .show()
                        else model.selectProvider(id)
                    }
                }
                button("Neptune", getString(R.string.neptune_core_no_account), null)
            }
        }
    }

    class Selector : Fragment(R.layout.fragment_extension_login_selector) {
        private val loginViewModel by lazy {
            requireParentFragment().viewModel<LoginViewModel>().value
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            setupTransition(view)
            val binding = FragmentExtensionLoginSelectorBinding.bind(view)
            val client = loginViewModel.loginClient
            val clients = listOfNotNull(
                if (client is LoginClient.WebView) {
                    val button = ItemExtensionButtonBinding.inflate(
                        layoutInflater, binding.loginToggleGroup, false
                    ).root
                    button.text = getString(R.string.webview)
                    button.setIconResource(R.drawable.ic_language)
                    button to { loginViewModel.changeFragment(LoginViewModel.FragmentType.WebView) }
                } else null,
                *(if (client is LoginClient.CustomInput) {
                    val forms = runCatching { client.forms }.getOrNull().orEmpty()
                    forms.mapIndexed { index, it ->
                        val button = ItemExtensionButtonBinding.inflate(
                            layoutInflater, binding.loginToggleGroup, false
                        ).root
                        button.text = it.label
                        button.setIconResource(getIcon(it.icon))
                        button to {
                            loginViewModel.changeFragment(
                                LoginViewModel.FragmentType.CustomInput(index)
                            )
                        }
                    }
                } else listOf()).toTypedArray(),
            )
            var selecting = false
            clients.forEach { (button, action) ->
                val density = resources.displayMetrics.density
                button.id = View.generateViewId()
                button.cornerRadius = (26f * density).roundToInt()
                button.stateListAnimator = null
                button.pressMotion()
                button.setOnClickListener {
                    if (selecting) return@setOnClickListener
                    selecting = true
                    (parentFragment as? LoginFragment)?.methodAnchor = WeakReference(button)
                    action()
                }
                binding.loginToggleGroup.addView(button)
            }
        }
    }

    class WebView : Fragment(R.layout.fragment_webview) {
        private val loginViewModel by lazy {
            requireParentFragment().viewModel<LoginViewModel>().value
        }
        private val extension by lazy {
            loginViewModel.extension.value
        }
        private val webViewRequest by lazy {
            (loginViewModel.loginClient as? LoginClient.WebView)?.webViewRequest
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            setupTransition(view, axis = MaterialSharedAxis.X)
            val binding = FragmentWebviewBinding.bind(view)
            val req = webViewRequest ?: return
            val callback = requireActivity().configure(
                binding.webview, binding.progress, req, true
            ) {
                if (it == null) loginViewModel.loading.value = true
                else loginViewModel.onWebViewStop(it)
            }
            requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, callback)
        }
    }

    class CustomInput : Fragment(R.layout.fragment_extension_login_custom_input) {
        private val loginViewModel by lazy {
            requireParentFragment().viewModel<LoginViewModel>().value
        }
        private val extension by lazy { loginViewModel.extension.value }
        private val formIndex by lazy { requireArguments().getInt("formIndex", 0) }
        private val form by lazy {
            (loginViewModel.loginClient as? LoginClient.CustomInput)?.forms?.getOrNull(formIndex)
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            setupTransition(view, axis = MaterialSharedAxis.X)
            val form = form ?: run {
                message(Message("No form found for extension ${extension?.id}"))
                parentFragmentManager.popBackStack()
                return
            }
            val binding = FragmentExtensionLoginCustomInputBinding.bind(view)
            binding.run {
                val dp = resources.displayMetrics.density
                form.inputFields.forEachIndexed { index, field ->
                    val input = ItemInputBinding.inflate(
                        layoutInflater, customInput, false
                    )
                    input.root.id = field.key.hashCode()
                    input.editText.id = "${field.key}_input".hashCode()
                    input.root.hint = field.label
                    input.root.isErrorEnabled = false
                    input.root.setBoxCornerRadii(26f * dp, 26f * dp, 26f * dp, 26f * dp)
                    input.root.setStartIconDrawable(getIcon(field.type))
                    input.root.endIconMode = if (field.type == Type.Password)
                        TextInputLayout.END_ICON_PASSWORD_TOGGLE else TextInputLayout.END_ICON_NONE
                    input.root.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (24f * dp).roundToInt() }
                    input.editText.minHeight = (52f * dp).roundToInt()
                    input.editText.inputType = when (field.type) {
                        Type.Email -> TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                        Type.Password -> TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD
                        Type.Number -> TYPE_CLASS_NUMBER
                        Type.Url -> TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_URI
                        else -> TYPE_CLASS_TEXT
                    }
                    input.editText.setText(loginViewModel.inputs[field.key])
                    input.editText.doAfterTextChanged { editable ->
                        loginViewModel.inputs[field.key] =
                            editable.toString().takeIf { it.isNotBlank() }
                    }
                    input.editText.setOnEditorActionListener { _, _, _ ->
                        if (index < form.inputFields.size - 1) {
                            (customInput.getChildAt(index + 1) as? TextInputLayout)
                                ?.editText?.requestFocus()
                        } else loginCustomSubmit.performClick()
                        true
                    }

                    customInput.addView(input.root)
                }
                loginCustomSubmit.pressMotion()
                loginCustomSubmit.setOnClickListener {
                    form.inputFields.forEach {
                        if (it.isRequired && loginViewModel.inputs[it.key].isNullOrEmpty()) {
                            message(Message(getString(R.string.x_is_required, it.label)))
                            return@setOnClickListener
                        }
                        val regex = it.regex
                        if (regex != null && !loginViewModel.inputs[it.key].isNullOrEmpty()) {
                            if (!loginViewModel.inputs[it.key]!!.matches(regex)) {
                                message(
                                    Message(
                                        getString(R.string.regex_invalid, it.label, regex.pattern)
                                    )
                                )
                                return@setOnClickListener
                            }
                        }
                    }
                    loginViewModel.onCustomTextInputSubmit(form)
                }
            }
        }

        private fun message(m: Message) {
            lifecycleScope.launch {
                loginViewModel.messageFlow.emit(m)
            }
        }
    }
}