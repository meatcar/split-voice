package com.github.meatcar.splitvoice;

import static com.github.meatcar.splitvoice.RoutingTest.*;
import static org.junit.Assert.*;

import android.media.AudioManager;
import com.github.meatcar.splitvoice.RouteTrial.Target;

import org.junit.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;

public class RouteTrialTest {
    static final class MemoryBackend implements RouteTrial.Backend {
        int mode = AudioManager.MODE_IN_COMMUNICATION;
        final List<Device> devices = new ArrayList<>();
        String app;
        List<Integer> sources = List.of();
        RouteTrial.Use micUse;
        RouteTrial.Use outputUse;
        boolean hidesPlayers;
        final List<Device> input = new ArrayList<>();
        final List<Device> output = new ArrayList<>();
        final EnumMap<Target, List<Device>> other = new EnumMap<>(Target.class);
        Target unsupported;
        Target rejected;
        Set<String> refuses = Set.of();
        Set<String> rejects = Set.of();
        int writes;

        @Override public int mode() { return mode; }
        @Override public boolean sco() { return false; }
        @Override public List<Device> devices() { return devices; }
        @Override public RouteTrial.Voice voice(boolean includeInputs) {
            Integer type = includeInputs && micUse != null && !micUse.devices().isEmpty() ? micUse.devices().get(0).type() : null;
            return new RouteTrial.Voice(app, micUse, sources.stream().map(source ->
                    new RouteTrial.Recording(source, type, micUse != null && micUse.muted())).toList());
        }
        @Override public RouteTrial.Use playing() throws NoSuchMethodException {
            if (hidesPlayers) throw new NoSuchMethodException("getPlayerState");
            return outputUse;
        }
        List<Device> devicesFor(Target target) {
            if (target == Target.VOICE) return input;
            if (target == Target.OUTPUT) return output;
            return other.computeIfAbsent(target, ignored -> new ArrayList<>());
        }
        @Override public List<Device> preferences(Target target) {
            if (target == unsupported) throw new IllegalStateException("unavailable");
            List<Device> result = new ArrayList<>();
            for (Device device : devicesFor(target)) {
                result.add(new Device(0, device.input(), device.type(), device.address(), ""));
            }
            return result;
        }
        @Override public void prefer(Target target, Device device) {
            writes++;
            if (target == rejected) throw new IllegalStateException("rejected preset");
            List<Device> side = devicesFor(target);
            if (device != null && rejects.contains(device.key())) throw new IllegalStateException("rejected");
            side.clear();
            if (device != null && !refuses.contains(device.key())) side.add(device);
        }
    }

    @Test public void setsWhenEmptyAndOwnsWhatAndroidKept() throws Exception {
        MemoryBackend audio = new MemoryBackend();
        RouteTrial.Side side = RouteTrial.route(audio, Target.VOICE, List.of(), DJI);
        assertTrue(DJI.sameEndpoint(side.owned()));
        assertFalse(side.foreign());
        assertFalse(side.refused());
        assertTrue(RouteTrial.holds(audio.input, DJI));
    }

    @Test public void replacesOnlyItsOwnPreference() throws Exception {
        MemoryBackend audio = new MemoryBackend();
        audio.input.add(WIRED);
        RouteTrial.Side ours = RouteTrial.route(audio, Target.VOICE, List.of(WIRED), DJI);
        assertTrue(RouteTrial.holds(audio.input, DJI));
        assertTrue(DJI.sameEndpoint(ours.owned()));

        audio.output.add(SPEAKER);
        RouteTrial.Side theirs = RouteTrial.route(audio, Target.OUTPUT, List.of(JABRA), JABRA);
        assertTrue(theirs.foreign());
        assertNull(theirs.owned());
        assertTrue(RouteTrial.holds(audio.output, SPEAKER));
        assertTrue(RouteTrial.holds(theirs.actual(), SPEAKER));
    }

    @Test public void aPreferenceThatAlreadyMatchesIsNotClaimed() throws Exception {
        MemoryBackend audio = new MemoryBackend();
        audio.output.add(JABRA);
        RouteTrial.Side side = RouteTrial.route(audio, Target.OUTPUT, List.of(), JABRA);
        assertNull(side.owned());
        assertFalse(side.foreign());
        assertEquals(0, audio.writes);
    }

    @Test public void refusalIsReportedWhetherAndroidThrowsOrDropsTheDevice() throws Exception {
        MemoryBackend audio = new MemoryBackend();
        audio.refuses = Set.of(JABRA.key());
        RouteTrial.Side dropped = RouteTrial.route(audio, Target.OUTPUT, List.of(), JABRA);
        assertTrue(dropped.refused());
        assertNull(dropped.owned());

        audio.rejects = Set.of(DJI.key());
        RouteTrial.Side thrown = RouteTrial.route(audio, Target.VOICE, List.of(), DJI);
        assertTrue(thrown.refused());
        assertNull(thrown.owned());
        assertTrue(audio.input.isEmpty());
    }

    @Test public void outsideAVoiceChatItOnlyClearsItsOwnPreference() throws Exception {
        MemoryBackend audio = new MemoryBackend();
        audio.input.add(DJI);
        audio.output.add(SPEAKER);
        audio.mode = AudioManager.MODE_NORMAL;
        RouteTrial.Side input = RouteTrial.route(audio, Target.VOICE, List.of(DJI), DJI);
        RouteTrial.Side output = RouteTrial.route(audio, Target.OUTPUT, List.of(JABRA), null);
        assertTrue(audio.input.isEmpty());
        assertNull(input.owned());
        assertFalse(input.refused());
        assertTrue(output.foreign());
        assertTrue(RouteTrial.holds(audio.output, SPEAKER));
    }

    @Test public void aRecordOfTwoDevicesCoversACrashBetweenRecordAndWrite() throws Exception {
        MemoryBackend audio = new MemoryBackend();
        audio.input.add(WIRED);
        RouteTrial.Side side = RouteTrial.route(audio, Target.VOICE, List.of(DJI, WIRED), PHONE_MIC);
        assertFalse(side.foreign());
        assertTrue(RouteTrial.holds(audio.input, PHONE_MIC));
    }
}
