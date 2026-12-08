package com.github.meatcar.splitvoice

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecordingConfiguration

/**
 * Runs an action on the main thread when the audio mode, the connected devices or the active recordings change.
 * With [players], it also runs during a call when the active players change.
 */
class AudioWatch(private val context: Context, private val players: Boolean, private val action: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val modeListener = AudioManager.OnModeChangedListener { action() }
    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(devices: Array<AudioDeviceInfo>) = action()
        override fun onAudioDevicesRemoved(devices: Array<AudioDeviceInfo>) = action()
    }
    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) = action()
    }
    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            if (audio.mode == AudioManager.MODE_IN_COMMUNICATION) action()
        }
    }
    private var watching = false

    fun start() {
        if (watching) return
        watching = true
        audio.addOnModeChangedListener(context.mainExecutor, modeListener)
        audio.registerAudioDeviceCallback(deviceCallback, null)
        audio.registerAudioRecordingCallback(recordingCallback, null)
        if (players) audio.registerAudioPlaybackCallback(playbackCallback, null)
    }

    fun stop() {
        if (!watching) return
        watching = false
        if (players) audio.unregisterAudioPlaybackCallback(playbackCallback)
        audio.unregisterAudioRecordingCallback(recordingCallback)
        audio.unregisterAudioDeviceCallback(deviceCallback)
        audio.removeOnModeChangedListener(modeListener)
    }
}
