package com.github.meatcar.splitvoice;

import static com.github.meatcar.splitvoice.RoutingTest.*;
import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaRecorder.AudioSource;
import android.os.Bundle;
import com.github.meatcar.splitvoice.RouteTrial.Target;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37)
public class RouteControllerTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private final SharedPreferences journal = context.getSharedPreferences("routing-recovery", Context.MODE_PRIVATE);
    private final Settings settings = new Settings(context);

    private RouteController connect(FakeRouteService remote) throws Exception {
        RouteController routes = new RouteController(context);
        ReflectionHelpers.setField(routes, "service", remote);
        routes.refresh();
        FakeRouteService.awaitIdle(routes);
        return routes;
    }

    private static void call(FakeRouteService remote, String app) {
        remote.audio.mode = AudioManager.MODE_IN_COMMUNICATION;
        remote.audio.app = app;
    }

    private static void hangUp(FakeRouteService remote) {
        remote.audio.mode = AudioManager.MODE_NORMAL;
        remote.audio.app = null;
    }

    private static void refresh(RouteController routes) throws Exception {
        routes.refresh();
        FakeRouteService.awaitIdle(routes);
    }

    private static void assertLine(String device, String why, RouteController.Line line) {
        assertEquals(device, line.getDevice());
        assertEquals(why, line.getWhy());
    }

    private static void assertCheck(RouteController.Health health, String summary, RouteController.Line line) {
        assertEquals(health, line.getCheck().getHealth());
        assertEquals(summary, line.getCheck().getSummary());
    }

    @Test public void inspectReadsCallActivityOnlyInACallAndSurvivesAPhoneThatHidesIt() throws Exception {
        RouteTrialTest.MemoryBackend audio = new RouteTrialTest.MemoryBackend();
        audio.hidesPlayers = true;
        audio.micUse = new RouteTrial.Use(List.of(DJI), false);
        audio.mode = AudioManager.MODE_NORMAL;
        Bundle idle = new Bundle();
        RouteTrial.inspect(audio, idle, false);
        assertFalse(idle.containsKey("inputUse"));
        assertFalse(idle.containsKey("outputUnknown"));

        audio.mode = AudioManager.MODE_IN_COMMUNICATION;
        Bundle call = new Bundle();
        RouteTrial.inspect(audio, call, false);
        assertTrue(call.getBoolean("outputUnknown"));
        assertTrue(RouteTrial.Use.fromBundle(call.getBundle("inputUse")).devices().get(0).sameEndpoint(DJI));
    }

    @Test public void eachRowChecksWhatTheCallActuallyUses() throws Exception {
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        call(remote, "com.discord");
        remote.audio.micUse = new RouteTrial.Use(List.of(new Device(99, true, DJI.type(), DJI.address(), "")), false);
        RouteController routes = connect(remote);
        assertCheck(RouteController.Health.ACTIVE, "Recording from DJI Mic", routes.line(routes.status(), true));
        assertCheck(RouteController.Health.IDLE, "Not playing", routes.line(routes.status(), false));
        assertEquals("Split", routes.headline());

        remote.audio.micUse = new RouteTrial.Use(List.of(PHONE_MIC), false);
        remote.audio.outputUse = new RouteTrial.Use(List.of(SPEAKER, JABRA), false);
        refresh(routes);
        RouteController.Line mic = routes.line(routes.status(), true);
        assertCheck(RouteController.Health.PROBLEM, "Recording from Phone mic", mic);
        assertTrue(mic.getCheck().getHelp(), mic.getCheck().getHelp().startsWith("com.discord records from Phone mic, not DJI Mic."));
        assertCheck(RouteController.Health.ACTIVE, "Playing on Jabra Elite 10", routes.line(routes.status(), false));
        assertEquals("Split", routes.headline());

        remote.audio.outputUse = new RouteTrial.Use(List.of(SPEAKER), false);
        refresh(routes);
        assertCheck(RouteController.Health.PROBLEM, "Playing on Phone speaker", routes.line(routes.status(), false));
        assertEquals("Not split", routes.headline());

        remote.audio.hidesPlayers = true;
        refresh(routes);
        assertCheck(RouteController.Health.IDLE, "Activity unknown", routes.line(routes.status(), false));
        assertEquals("Split", routes.headline());
        assertTrue(RouteTrial.holds(remote.audio.output, JABRA));
        remote.audio.hidesPlayers = false;

        remote.audio.micUse = new RouteTrial.Use(List.of(DJI), true);
        remote.audio.outputUse = new RouteTrial.Use(List.of(JABRA), true);
        refresh(routes);
        assertCheck(RouteController.Health.PROBLEM, "Silenced by Android", routes.line(routes.status(), true));
        assertCheck(RouteController.Health.PROBLEM, "Muted", routes.line(routes.status(), false));
    }

    @Test public void androidsChoiceAcceptsWhicheverDeviceTheCallUses() throws Exception {
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA);
        call(remote, "com.discord");
        remote.audio.micUse = new RouteTrial.Use(List.of(PHONE_MIC), false);
        remote.audio.outputUse = new RouteTrial.Use(List.of(new Device(70, false, JABRA.type(), JABRA.address(), "")), false);
        RouteController routes = connect(remote);
        assertLine("Android's choice", null, routes.line(routes.status(), false));
        assertCheck(RouteController.Health.ACTIVE, "Recording from Phone mic", routes.line(routes.status(), true));
        assertCheck(RouteController.Health.ACTIVE, "Playing on Jabra Elite 10", routes.line(routes.status(), false));
    }

    @Test public void automaticRecordsBeforeWritingAndCleansUpWhenTheCallEnds() throws Exception {
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA_MIC, JABRA, DJI);
        remote.beforeRoute = () -> {
            if (remote.audio.mode == AudioManager.MODE_IN_COMMUNICATION) {
                assertTrue(journal.getString("input", "").contains(DJI.address()));
                assertTrue(journal.getString("output", "").contains(JABRA.address()));
            }
        };
        RouteController routes = connect(remote);
        assertTrue(routes.state() instanceof RouteController.State.Ready);
        assertFalse(routes.pending());

        call(remote, "com.discord");
        refresh(routes);
        assertTrue(routes.state() instanceof RouteController.State.Call);
        assertTrue(RouteTrial.holds(remote.audio.input, DJI));
        assertTrue(RouteTrial.holds(remote.audio.output, JABRA));
        assertEquals("Split", routes.headline());
        assertLine("DJI Mic", null, routes.line(routes.status(), true));
        assertTrue(routes.pending());
        assertEquals(List.of("com.discord"), settings.seen());

        hangUp(remote);
        refresh(routes);
        assertTrue(routes.state() instanceof RouteController.State.Ready);
        assertTrue(remote.audio.input.isEmpty());
        assertTrue(remote.audio.output.isEmpty());
        assertFalse(routes.pending());
    }

    @Test public void experimentalAutomaticFollowsBothDevicesBeforeRecordingAndLeavesPlaybackAlone() throws Exception {
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA_MIC, JABRA, DJI);
        RouteController routes = connect(remote);
        assertEquals(0, remote.audio.writes);
        settings.setAutomaticRecordings(true);
        FakeRouteService.awaitIdle(routes);
        assertEquals(6, remote.audio.writes);
        assertEquals(java.util.Set.of(AudioSource.MIC, AudioSource.CAMCORDER, AudioSource.VOICE_RECOGNITION,
                AudioSource.UNPROCESSED, AudioSource.VOICE_PERFORMANCE), remote.audio.other.keySet().stream()
                .map(Target::getPreset).collect(java.util.stream.Collectors.toSet()));
        for (var devices : remote.audio.other.values()) assertTrue(RouteTrial.holds(devices, DJI));
        assertTrue(RouteTrial.holds(remote.audio.input, DJI));
        assertTrue(remote.audio.output.isEmpty());
        assertTrue(routes.pending());

        remote.audio.devices.remove(JABRA);
        refresh(routes);
        assertEquals(12, remote.audio.writes);
        assertFalse(routes.pending());
        remote.audio.devices.add(new Device(45, false, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "33:44", "Classic"));
        refresh(routes);
        assertEquals(18, remote.audio.writes);
        remote.audio.devices.remove(DJI);
        refresh(routes);
        assertEquals(24, remote.audio.writes);
        assertFalse(routes.pending());
    }

    @Test public void unplugBetweenInspectionAndWritePreventsBothSidesOfTheSplit() throws Exception {
        settings.setAutomaticRecordings(true);
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        call(remote, "com.chat");
        remote.beforeRoute = () -> {
            if (remote.audio.devices.remove(DJI)) {
                assertTrue(journal.getString("recognition", "").contains(DJI.address()));
            }
        };
        RouteController routes = connect(remote);
        assertEquals(0, remote.audio.writes);
        assertFalse(routes.pending());
    }

    @Test public void experimentalMicRespectsCallChoicesAndResumesAfterHangup() throws Exception {
        settings.setAutomaticRecordings(true);
        settings.setOverride("com.chat", Settings.OFF);
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        RouteController routes = connect(remote);
        call(remote, "com.chat");
        refresh(routes);
        assertFalse(routes.pending());
        assertEquals("Off", routes.headline());
        for (var devices : remote.audio.other.values()) assertTrue(devices.isEmpty());
        routes.pickForCall(Settings.AUTO);
        FakeRouteService.awaitIdle(routes);
        assertTrue(RouteTrial.holds(remote.audio.output, JABRA));
        hangUp(remote);
        refresh(routes);
        assertTrue(remote.audio.output.isEmpty());
        assertTrue(RouteTrial.holds(remote.audio.input, DJI));
        settings.setAllApps(Settings.OFF);
        FakeRouteService.awaitIdle(routes);
        assertFalse(routes.pending());
        for (var devices : remote.audio.other.values()) assertTrue(devices.isEmpty());
    }

    @Test public void failedCleanupOfOnePresetSurvivesRestartWithoutClaimingOtherAppsMics() throws Exception {
        settings.setAutomaticRecordings(true);
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        remote.audio.devicesFor(Target.CAMERA).add(DJI);
        remote.audio.devicesFor(Target.RAW).add(PHONE_MIC);
        remote.audio.rejected = Target.PERFORMANCE;
        RouteController routes = connect(remote);
        assertTrue(RouteTrial.holds(remote.audio.devicesFor(Target.RECOGNITION), DJI));
        assertTrue(remote.audio.devicesFor(Target.PERFORMANCE).isEmpty());
        remote.audio.unsupported = Target.RECOGNITION;
        settings.setAutomaticRecordings(false);
        FakeRouteService.awaitIdle(routes);
        assertTrue(routes.pending());
        assertEquals(RouteController.State.Error.INSTANCE, routes.state());
        assertTrue(remote.audio.input.isEmpty());
        assertTrue(remote.audio.devicesFor(Target.MIC).isEmpty());
        remote.audio.unsupported = null;
        RouteController restarted = connect(remote);
        assertFalse(restarted.pending());
        assertTrue(remote.audio.devicesFor(Target.RECOGNITION).isEmpty());
        assertTrue(RouteTrial.holds(remote.audio.devicesFor(Target.CAMERA), DJI));
        assertTrue(RouteTrial.holds(remote.audio.devicesFor(Target.RAW), PHONE_MIC));
    }

    @Test public void withoutAnExternalMicAutomaticChangesNothing() throws Exception {
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA_MIC, JABRA);
        call(remote, "com.discord");
        RouteController routes = connect(remote);
        assertEquals("Not split", routes.headline());
        assertLine("Android's choice", "No USB or wired mic connected", routes.line(routes.status(), true));
        assertLine("Android's choice", null, routes.line(routes.status(), false));
        assertEquals(0, remote.audio.writes);
        assertFalse(routes.pending());
    }

    @Test public void unplugAndReplugMidCallFollowsTheProfileOrder() throws Exception {
        Profile walking = settings.create("Walking");
        settings.save(walking.withSide(true, List.of(saved(DJI), saved(JABRA_MIC))).withSide(false, List.of(saved(JABRA))));
        settings.setAllApps(walking.id());
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA_MIC, JABRA, DJI);
        call(remote, "com.discord");
        RouteController routes = connect(remote);
        assertTrue(RouteTrial.holds(remote.audio.input, DJI));

        remote.audio.devices.remove(DJI);
        remote.audio.input.clear();
        refresh(routes);
        assertTrue(RouteTrial.holds(remote.audio.input, JABRA_MIC));
        assertEquals("com.discord · Walking", routes.detail());

        Device replugged = new Device(50, true, AudioDeviceInfo.TYPE_USB_DEVICE, "card=2;device=0", "DJI Mic");
        remote.audio.devices.add(replugged);
        refresh(routes);
        assertTrue(RouteTrial.holds(remote.audio.input, replugged));
        hangUp(remote);
        refresh(routes);
        assertTrue(remote.audio.input.isEmpty());
        assertFalse(routes.pending());
    }

    @Test public void refusedDevicesAreSkippedAndNamedUntilTheCallEnds() throws Exception {
        Profile desk = settings.create("Desk");
        settings.save(desk.withSide(false, List.of(saved(JABRA), saved(SPEAKER))));
        settings.setAllApps(desk.id());
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA);
        remote.audio.refuses = java.util.Set.of(JABRA.key());
        call(remote, "com.discord");
        RouteController routes = connect(remote);
        assertTrue(RouteTrial.holds(remote.audio.output, SPEAKER));
        assertLine("Phone speaker", "Android refused Jabra Elite 10", routes.line(routes.status(), false));

        hangUp(remote);
        refresh(routes);
        remote.audio.refuses = java.util.Set.of();
        call(remote, "com.discord");
        refresh(routes);
        assertTrue(RouteTrial.holds(remote.audio.output, JABRA));
        assertTrue(routes.status().refused().isEmpty());
    }

    @Test public void anotherAppsChoiceWinsAndOutlivesTheCall() throws Exception {
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        remote.audio.output.add(SPEAKER);
        call(remote, "com.discord");
        RouteController routes = connect(remote);
        assertTrue(RouteTrial.holds(remote.audio.input, DJI));
        assertTrue(RouteTrial.holds(remote.audio.output, SPEAKER));
        assertLine("Phone speaker", "Chosen by another app. Split Voice leaves it alone.", routes.line(routes.status(), false));

        hangUp(remote);
        refresh(routes);
        assertTrue(remote.audio.input.isEmpty());
        assertTrue(RouteTrial.holds(remote.audio.output, SPEAKER));
        assertFalse(routes.pending());
    }

    @Test public void appOverridesApplyAndAPickLastsOnlyForThisCall() throws Exception {
        settings.setOverride("com.whatsapp", Settings.OFF);
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        call(remote, "com.whatsapp");
        RouteController routes = connect(remote);
        assertEquals("Off", routes.headline());
        assertTrue(remote.audio.input.isEmpty());

        routes.pickForCall(Settings.AUTO);
        FakeRouteService.awaitIdle(routes);
        assertTrue(RouteTrial.holds(remote.audio.input, DJI));
        assertTrue(routes.status().picked());
        assertEquals("com.whatsapp · Automatic · this call", routes.detail());
        routes.pickForCall(routes.nextChoice());
        FakeRouteService.awaitIdle(routes);
        assertTrue(remote.audio.input.isEmpty());
        assertFalse(routes.status().picked());

        routes.pickForCall(Settings.AUTO);
        FakeRouteService.awaitIdle(routes);
        hangUp(remote);
        refresh(routes);
        call(remote, "com.whatsapp");
        refresh(routes);
        assertTrue(remote.audio.input.isEmpty());
        assertEquals(Settings.OFF, routes.status().choice());
    }

    @Test public void deletingAProfileMidCallMovesItsAppsBackToAllApps() throws Exception {
        Profile phone = settings.create("Phone");
        settings.save(phone.withSide(true, List.of(saved(PHONE_MIC))));
        settings.setOverride("com.discord", phone.id());
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        call(remote, "com.discord");
        RouteController routes = connect(remote);
        assertTrue(RouteTrial.holds(remote.audio.input, PHONE_MIC));

        settings.delete(phone.id());
        FakeRouteService.awaitIdle(routes);
        assertTrue(RouteTrial.holds(remote.audio.input, DJI));
        assertEquals(Settings.AUTO, routes.status().choice());
        assertTrue(settings.overrides().isEmpty());
    }

    @Test public void aNewProcessRestoresWhatTheOldOneLeftBehind() throws Exception {
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        call(remote, "com.discord");
        connect(remote);
        assertTrue(RouteTrial.holds(remote.audio.input, DJI));

        hangUp(remote);
        RouteController restarted = new RouteController(context);
        assertTrue(restarted.pending());
        assertEquals(RouteController.State.Recovery.INSTANCE, restarted.state());
        ReflectionHelpers.setField(restarted, "service", remote);
        refresh(restarted);
        assertTrue(remote.audio.input.isEmpty());
        assertTrue(remote.audio.output.isEmpty());
        assertFalse(restarted.pending());
    }

    @Test public void theRecordFromVersion35IsStillRestored() throws Exception {
        assertTrue(journal.edit().putBoolean("pending", true).putString("receiver", DJI.address())
                .putString("earbuds", JABRA.address()).commit());
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        remote.audio.input.add(DJI);
        remote.audio.output.add(JABRA);
        RouteController routes = new RouteController(context);
        assertTrue(routes.pending());
        ReflectionHelpers.setField(routes, "service", remote);
        refresh(routes);
        assertTrue(remote.audio.input.isEmpty());
        assertTrue(remote.audio.output.isEmpty());
        assertFalse(routes.pending());
    }

    @Test public void aDeadServiceKeepsTheRecord() throws Exception {
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        call(remote, "com.discord");
        RouteController routes = connect(remote);
        remote.dead = true;
        hangUp(remote);
        refresh(routes);
        assertFalse(routes.connected());
        assertTrue(routes.pending());
        assertEquals(RouteController.State.Recovery.INSTANCE, routes.state());
    }

    @Test public void eventsDuringARouteCoalesceIntoOneMorePass() throws Exception {
        FakeRouteService remote = new FakeRouteService(PHONE_MIC, SPEAKER, JABRA, DJI);
        call(remote, "com.discord");
        remote.holdRoute = new CountDownLatch(1);
        RouteController routes = new RouteController(context);
        ReflectionHelpers.setField(routes, "service", remote);
        routes.refresh();
        try {
            assertTrue(remote.enteredRoute.await(2, TimeUnit.SECONDS));
            assertEquals(RouteController.State.Working.INSTANCE, routes.state());
            routes.refresh();
            routes.refresh();
            routes.pickForCall(Settings.OFF);
        } finally {
            remote.holdRoute.countDown();
        }
        FakeRouteService.awaitIdle(routes);
        assertEquals(2, remote.routeCalls);
        assertTrue(remote.audio.input.isEmpty());
        assertEquals("Off", routes.headline());
    }
}
