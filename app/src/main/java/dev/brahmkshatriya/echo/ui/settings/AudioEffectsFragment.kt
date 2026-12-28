package dev.brahmkshatriya.echo.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.databinding.FragmentAudioFxBinding
import dev.brahmkshatriya.echo.databinding.FragmentGenericCollapsableBinding
import dev.brahmkshatriya.echo.playback.audio.NeptuneAudioLab
import dev.brahmkshatriya.echo.playback.listener.EffectsListener.Companion.deleteGlobalFx
import dev.brahmkshatriya.echo.playback.listener.EffectsListener.Companion.globalFx
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyContentInsets
import dev.brahmkshatriya.echo.ui.common.UiViewModel.Companion.applyInsets
import dev.brahmkshatriya.echo.ui.extensions.login.LoginFragment.Companion.bind
import dev.brahmkshatriya.echo.ui.player.audiofx.AudioEffectsBottomSheet.Companion.bind
import dev.brahmkshatriya.echo.ui.player.audiofx.AudioEffectsBottomSheet.Companion.onEqualizerClicked
import dev.brahmkshatriya.echo.utils.ui.AutoClearedValue.Companion.autoCleared
import dev.brahmkshatriya.echo.utils.ui.FastScrollerHelper
import dev.brahmkshatriya.echo.utils.ui.prefs.NeptunePreferencePicker

class AudioEffectsFragment : Fragment() {

    private var binding: FragmentGenericCollapsableBinding by autoCleared()
    private val fragment get() =
        childFragmentManager.findFragmentById(R.id.genericFragmentContainer) as? AudioFxFragment

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentGenericCollapsableBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.bind(this)
        binding.extensionIcon.isVisible = false
        binding.toolBar.title = getString(R.string.audio_fx)
        // Preserve the restored child and its picker during recreation.
        if (fragment == null) childFragmentManager.beginTransaction()
            .replace(R.id.genericFragmentContainer, AudioFxFragment()).commit()

        binding.toolBar.inflateMenu(R.menu.refresh_menu)
        binding.toolBar.setOnMenuItemClickListener {
            val context = requireContext()
            context.deleteGlobalFx()
            fragment?.bind()
            true
        }
    }

    class AudioFxFragment : Fragment() {
        var binding by autoCleared<FragmentAudioFxBinding>()

        override fun onCreateView(
            inflater: LayoutInflater,
            container: ViewGroup?,
            savedInstanceState: Bundle?
        ): View {
            binding = FragmentAudioFxBinding.inflate(inflater, container, false)
            return binding.root
        }

        fun bind() {
            binding.bind(requireContext().globalFx()) { onEqualizerClicked() }
            val host = binding.neptuneAudioLabHost
            host.isVisible = true
            if (host.childCount == 0) {
                val bassSlider = binding.bassBoostSlider
                host.addView(NeptuneAudioLabView(requireContext(), this) { suppressed ->
                    bassSlider.isEnabled = !suppressed
                }, ViewGroup.LayoutParams(-1, -2))
            }
            binding.bassBoostSlider.isEnabled = !NeptuneAudioLab.resolve(requireContext()).config.suppressLegacy
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            bind()
            childFragmentManager.setFragmentResultListener(
                NeptuneAudioLabView.PICKER_RESULT, viewLifecycleOwner
            ) { _, data ->
                val choice = data.getString(NeptunePreferencePicker.RESULT_VALUE)
                    ?: return@setFragmentResultListener
                (binding.neptuneAudioLabHost.getChildAt(0) as? NeptuneAudioLabView)
                    ?.applyPickerChoice(choice)
            }
            binding.root.apply {
                clipToPadding = false
                applyInsets { applyContentInsets(it) }
                isVerticalScrollBarEnabled = false
                FastScrollerHelper.applyTo(this)
            }
        }
    }

    companion object {
        const val AUDIO_FX = "audio_fx"
    }
}