package com.github.meatcar.splitvoice;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaRecorder;
import android.os.Bundle;
import com.github.meatcar.splitvoice.RouteTrial.Target;

import java.util.List;

/** Runs as the shell user through app_process, like Shizuku runs RouteService. Prints PASS or a stack trace. */
public final class AudioServiceProbe {
    static final String PASS = "AudioServiceProbe PASS";

    /** With arguments "<package> playing|silent", checks only what the shell sees of that package's voice chat. */
    public static void main(String[] args) {
        try {
            if (args.length > 0) voice(args[0], args[1].equals("playing"));
            else route();
            System.out.println(PASS);
        } catch (Throwable failure) {
            failure.printStackTrace(System.out);
        }
        // NOTE: app_process waits for binder threads, which never stop; exit explicitly
        System.exit(0);
    }

    private static void voice(String expected, boolean playing) throws Exception {
        AudioServiceBackend audio = new AudioServiceBackend();
        RouteTrial.Voice voice = audio.voice(true);
        RouteTrial.require(expected.equals(voice.app()), "voice app lookup returned " + voice.app());
        RouteTrial.require(voice.recordings().stream().anyMatch(r -> r.source() == MediaRecorder.AudioSource.VOICE_COMMUNICATION
                && Integer.valueOf(AudioDeviceInfo.TYPE_BUILTIN_MIC).equals(r.type())), "recordings returned " + voice.recordings());
        RouteTrial.Use mic = voice.mic();
        RouteTrial.require(mic != null && mic.devices().size() == 1
                && mic.devices().get(0).type() == AudioDeviceInfo.TYPE_BUILTIN_MIC, "mic use returned " + mic);
        RouteTrial.Use output = audio.playing();
        if (playing) {
            RouteTrial.require(output != null && !output.devices().isEmpty() && !output.muted(), "output use returned " + output);
        } else {
            RouteTrial.require(output == null, "media or stopped voice players counted as voice chat: " + output);
        }
    }

    private static void route() throws Exception {
        AudioServiceBackend audio = new AudioServiceBackend();
        Bundle state = new Bundle();
        RouteTrial.inspect(audio, state, true);
        List<Device> devices = Device.fromBundles(state, "devices");
        RouteTrial.require(state.getInt("mode") == AudioManager.MODE_NORMAL, "unexpected audio mode " + state.getInt("mode"));

        Device mic = attached(devices, true, AudioDeviceInfo.TYPE_BUILTIN_MIC);
        Device speaker = attached(devices, false, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
        for (Target target : Target.values()) {
            RouteTrial.require(audio.preferences(target).isEmpty(), "already has a preference for " + target);
            Device wanted = target == Target.OUTPUT ? speaker : mic;
            try {
                audio.prefer(target, wanted);
                RouteTrial.require(RouteTrial.holds(audio.preferences(target), wanted), "readback differs for " + target);
            } finally {
                RouteTrial.route(audio, target, List.of(wanted), null);
            }
            RouteTrial.require(audio.preferences(target).isEmpty(), "preference left for " + target);
        }
    }

    // NOTE: audio policy rejects devices that are not attached; emulators have no USB or LE Audio devices
    private static Device attached(List<Device> devices, boolean input, int type) {
        for (Device device : devices) if (device.input() == input && device.type() == type) return device;
        throw new IllegalStateException("emulator has no attached device of type " + type);
    }
}
