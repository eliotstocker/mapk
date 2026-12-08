package mapk.layoutlib;

import com.android.ide.common.rendering.api.RenderSession;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;

final class LayoutlibBench {
    private static final List<String> ALL_SCENARIOS = Arrays.asList(
        "boot", "idle", "anim_gui", "anim_60hz", "anim_uncapped",
        "tap", "drag_60hz", "drag_120hz", "scroll", "key", "resize"
    );

    private LayoutlibBench() {
    }

    static void run(String[] args, File projectRoot) throws Exception {
        if(args.length < 2) {
            System.err.println("Usage: mapk bench <file.apk> [--size WxH] [--density F] [--scenarios csv] [--duration MS] [--warmup MS] [--setup steps] [--scenario-setup name=steps] [--tap-xy X,Y] [--json out.json]");
            System.exit(1);
        }
        File apkFile = new File(args[1]);
        int[] wh = parseSizeFlag(args, 412, 863);
        float density = parseFloatFlag(args, "--density", 1.0f);
        long durationMs = parseLongFlag(args, "--duration", 1200L);
        long warmupMs = parseLongFlag(args, "--warmup", 500L);
        String scenariosRaw = parseStringFlag(args, "--scenarios");
        String globalSetup = parseStringFlag(args, "--setup");
        String tapXyRaw = parseStringFlag(args, "--tap-xy");
        String jsonPath = parseStringFlag(args, "--json");
        Map<String, String> scenarioSetups = parseScenarioSetups(args);

        Set<String> scenarios = parseScenarios(scenariosRaw);
        System.setProperty("java.awt.headless", "true");

        File runtimeDir = new File(projectRoot, "libs/layoutlib/runtime");
        File androidJar = LayoutlibEngine.resolveDefaultAndroidJar();

        long createStart = System.nanoTime();
        LayoutlibRuntime rt = LayoutlibRuntime.create(apkFile, runtimeDir, androidJar, wh[0], wh[1], density);
        long createNs = System.nanoTime() - createStart;

        try {
            long launchStart = System.nanoTime();
            rt.launchLauncherActivity();
            long launchNs = System.nanoTime() - launchStart;

            long warmStart = System.nanoTime();
            if(warmupMs > 0L) {
                rt.pumpFrames(warmupMs);
            }
            rt.waitForSessionIdle();
            long warmNs = System.nanoTime() - warmStart;

            if(globalSetup != null && !globalSetup.isEmpty()) {
                rt.runScriptedSteps(globalSetup);
                rt.waitForSessionIdle();
            }

            int w = rt.getWidthPx();
            int h = rt.getHeightPx();
            int[] tapXy = parseTapXy(tapXyRaw, w / 2, h / 2);

            RecordingSink sink = new RecordingSink();
            rt.setPerfSink(sink);

            Map<String, String> scenarioJsons = new LinkedHashMap<>();
            if(scenarios.contains("boot")) {
                String bootJson = buildBootJson(createNs, launchNs, warmNs);
                scenarioJsons.put("boot", bootJson);
                System.out.printf(Locale.US, "[bench] boot: create=%.1fms launch=%.1fms warmup=%.1fms%n",
                    createNs / 1e6, launchNs / 1e6, warmNs / 1e6);
            }

            for(String name : ALL_SCENARIOS) {
                if("boot".equals(name) || !scenarios.contains(name)) {
                    continue;
                }
                String setup = scenarioSetups.get(name);
                if(setup != null && !setup.isEmpty()) {
                    rt.setPerfSink(null);
                    rt.runScriptedSteps(setup);
                    rt.waitForSessionIdle();
                    rt.setPerfSink(sink);
                }
                rt.waitForSessionIdle();
                sink.reset(rt.getLatestFrame());
                String resJson = runScenario(name, rt, sink, durationMs, w, h, tapXy);
                scenarioJsons.put(name, resJson);
            }

            String fullJson = buildFullJson(
                apkFile, rt, w, h, density, durationMs, warmupMs, scenarioJsons);
            if(jsonPath != null && !jsonPath.isEmpty()) {
                File out = new File(jsonPath);
                File parent = out.getParentFile();
                if(parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                Files.writeString(out.toPath(), fullJson, StandardCharsets.UTF_8);
                System.out.println("[bench] wrote JSON: " + out.getAbsolutePath());
            }
        } finally {
            rt.shutdown();
        }
    }

    private static String runScenario(String name, LayoutlibRuntime rt, RecordingSink sink,
            long durationMs, int w, int h, int[] tapXy) throws Exception {
        switch(name) {
            case "idle":
                return runIdleScenario(rt, sink, durationMs);
            case "anim_gui":
                return runAnimGuiScenario(rt, sink, durationMs);
            case "anim_60hz":
                return runAnimPacedScenario(rt, sink, durationMs, 60, PerfStats.FRAME_BUDGET_60_NS);
            case "anim_uncapped":
                return runAnimUncappedScenario(rt, sink, durationMs);
            case "tap":
                return runTapScenario(rt, sink, durationMs, tapXy[0], tapXy[1]);
            case "drag_60hz":
                return runDragScenario(rt, sink, durationMs, w, h, 60, PerfStats.FRAME_BUDGET_60_NS);
            case "drag_120hz":
                return runDragScenario(rt, sink, durationMs, w, h, 120, 8_333_333L);
            case "scroll":
                return runScrollScenario(rt, sink, durationMs, w, h);
            case "key":
                return runKeyScenario(rt, sink, durationMs);
            case "resize":
                return runResizeScenario(rt, sink, w, h);
            default:
                throw new IllegalArgumentException("Unknown benchmark scenario: " + name);
        }
    }

    private static String runIdleScenario(LayoutlibRuntime rt, RecordingSink sink, long durationMs) {
        long intervalNs = LayoutlibWindow.CALLBACK_TIMER_MS * 1_000_000L;
        long startNs = System.nanoTime();
        long endNs = startNs + durationMs * 1_000_000L;
        long nextNs = startNs;
        while(System.nanoTime() < endNs) {
            rt.tickCallbacks();
            nextNs += intervalNs;
            paceWaitUntil(nextNs);
        }
        rt.waitForSessionIdle();
        double elapsedSec = Math.max(1e-6, (System.nanoTime() - startNs) / 1e9);

        PerfStats.Stats cbStats = sink.tickCbStats();
        PerfStats.Stats frameStats = sink.frameTotalStats();
        int redundant = Math.max(0, sink.frameCount - sink.changedFrames);
        double redundantPct = sink.frameCount > 0 ? (redundant * 100.0 / sink.frameCount) : 0.0;

        System.out.printf(Locale.US,
            "[bench] idle: ticks=%d rendered=%d changed=%d redundant=%d (%.1f%%) cb_p50=%.2fms%n",
            sink.tickCount, sink.frameCount, sink.changedFrames, redundant, redundantPct, cbStats.p50Ms);

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"timer_interval_ms\":").append(LayoutlibWindow.CALLBACK_TIMER_MS);
        sb.append(",\"elapsed_ms\":").append(PerfStats.fmt(elapsedSec * 1000.0));
        sb.append(",\"ticks\":").append(sink.tickCount);
        sb.append(",\"ticks_ran_callbacks\":").append(sink.tickRanCount);
        sb.append(",\"rendered_frames\":").append(sink.frameCount);
        sb.append(",\"changed_frames\":").append(sink.changedFrames);
        sb.append(",\"redundant_frames\":").append(redundant);
        sb.append(",\"redundant_pct\":").append(PerfStats.fmt(redundantPct));
        sb.append(",\"callbacks_ms\":");
        cbStats.appendJson(sb);
        sb.append(",\"frame_ms\":");
        frameStats.appendJson(sb);
        sb.append('}');
        return sb.toString();
    }

    private static String runAnimGuiScenario(LayoutlibRuntime rt, RecordingSink sink, long durationMs) {
        long intervalNs = LayoutlibWindow.CALLBACK_TIMER_MS * 1_000_000L;
        long startNs = System.nanoTime();
        long endNs = startNs + durationMs * 1_000_000L;
        long nextNs = startNs;
        while(System.nanoTime() < endNs) {
            rt.tickCallbacks();
            nextNs += intervalNs;
            paceWaitUntil(nextNs);
        }
        rt.waitForSessionIdle();
        double elapsedSec = Math.max(1e-6, (System.nanoTime() - startNs) / 1e9);

        double fps = sink.frameCount / elapsedSec;
        double visualFps = sink.changedFrames / elapsedSec;
        double jank60Pct = sink.frameCount > 0 ? (sink.jank60Count * 100.0 / sink.frameCount) : 0.0;
        double jank30Pct = sink.frameCount > 0 ? (sink.jank30Count * 100.0 / sink.frameCount) : 0.0;
        PerfStats.Stats frameStats = sink.frameTotalStats();

        System.out.printf(Locale.US,
            "[bench] anim_gui (%dms timer): ticks=%d frames=%d changed=%d fps=%.1f visual=%.1f p95=%.2fms%n",
            LayoutlibWindow.CALLBACK_TIMER_MS, sink.tickCount, sink.frameCount, sink.changedFrames,
            fps, visualFps, frameStats.p95Ms);

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"timer_interval_ms\":").append(LayoutlibWindow.CALLBACK_TIMER_MS);
        sb.append(",\"elapsed_ms\":").append(PerfStats.fmt(elapsedSec * 1000.0));
        sb.append(",\"ticks\":").append(sink.tickCount);
        sb.append(",\"ticks_ran_callbacks\":").append(sink.tickRanCount);
        sb.append(",\"rendered_frames\":").append(sink.frameCount);
        sb.append(",\"changed_frames\":").append(sink.changedFrames);
        sb.append(",\"achieved_fps\":").append(PerfStats.fmt(fps));
        sb.append(",\"visual_fps\":").append(PerfStats.fmt(visualFps));
        sb.append(",\"jank_60_pct\":").append(PerfStats.fmt(jank60Pct));
        sb.append(",\"jank_30_pct\":").append(PerfStats.fmt(jank30Pct));
        sb.append(",\"frame_ms\":");
        frameStats.appendJson(sb);
        appendStageMeans(sb, sink);
        sb.append('}');
        return sb.toString();
    }

    private static String runAnimPacedScenario(LayoutlibRuntime rt, RecordingSink sink,
            long durationMs, int targetFps, long periodNs) {
        long startNs = System.nanoTime();
        long endNs = startNs + durationMs * 1_000_000L;
        long nextNs = startNs;
        while(System.nanoTime() < endNs) {
            rt.runBenchFrame(true);
            nextNs += periodNs;
            long now = System.nanoTime();
            if(nextNs < now) {
                //resync after a slow frame so we don't burst catch-up frames
                nextNs = now;
            } else {
                paceWaitUntil(nextNs);
            }
        }
        rt.waitForSessionIdle();
        double elapsedSec = Math.max(1e-6, (System.nanoTime() - startNs) / 1e9);

        double fps = sink.frameCount / elapsedSec;
        double visualFps = sink.changedFrames / elapsedSec;
        double jank60Pct = sink.frameCount > 0 ? (sink.jank60Count * 100.0 / sink.frameCount) : 0.0;
        double jank30Pct = sink.frameCount > 0 ? (sink.jank30Count * 100.0 / sink.frameCount) : 0.0;
        PerfStats.Stats frameStats = sink.frameTotalStats();

        System.out.printf(Locale.US,
            "[bench] anim_%dhz: frames=%d changed=%d fps=%.1f visual=%.1f p50=%.2fms p95=%.2fms jank60=%.1f%%%n",
            targetFps, sink.frameCount, sink.changedFrames, fps, visualFps,
            frameStats.p50Ms, frameStats.p95Ms, jank60Pct);

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"target_fps\":").append(targetFps);
        sb.append(",\"elapsed_ms\":").append(PerfStats.fmt(elapsedSec * 1000.0));
        sb.append(",\"rendered_frames\":").append(sink.frameCount);
        sb.append(",\"changed_frames\":").append(sink.changedFrames);
        sb.append(",\"achieved_fps\":").append(PerfStats.fmt(fps));
        sb.append(",\"visual_fps\":").append(PerfStats.fmt(visualFps));
        sb.append(",\"jank_60_pct\":").append(PerfStats.fmt(jank60Pct));
        sb.append(",\"jank_30_pct\":").append(PerfStats.fmt(jank30Pct));
        sb.append(",\"frame_ms\":");
        frameStats.appendJson(sb);
        appendStageMeans(sb, sink);
        sb.append('}');
        return sb.toString();
    }

    private static String runAnimUncappedScenario(LayoutlibRuntime rt, RecordingSink sink, long durationMs) {
        long startNs = System.nanoTime();
        long endNs = startNs + durationMs * 1_000_000L;
        while(System.nanoTime() < endNs) {
            rt.runBenchFrame(true);
        }
        rt.waitForSessionIdle();
        double elapsedSec = Math.max(1e-6, (System.nanoTime() - startNs) / 1e9);

        double maxFps = sink.frameCount / elapsedSec;
        double visualFps = sink.changedFrames / elapsedSec;
        double jank60Pct = sink.frameCount > 0 ? (sink.jank60Count * 100.0 / sink.frameCount) : 0.0;
        double jank30Pct = sink.frameCount > 0 ? (sink.jank30Count * 100.0 / sink.frameCount) : 0.0;
        PerfStats.Stats frameStats = sink.frameTotalStats();

        System.out.printf(Locale.US,
            "[bench] anim_uncapped: frames=%d changed=%d max_fps=%.1f visual=%.1f p50=%.2fms p95=%.2fms%n",
            sink.frameCount, sink.changedFrames, maxFps, visualFps, frameStats.p50Ms, frameStats.p95Ms);

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"elapsed_ms\":").append(PerfStats.fmt(elapsedSec * 1000.0));
        sb.append(",\"rendered_frames\":").append(sink.frameCount);
        sb.append(",\"changed_frames\":").append(sink.changedFrames);
        sb.append(",\"max_fps\":").append(PerfStats.fmt(maxFps));
        sb.append(",\"visual_fps\":").append(PerfStats.fmt(visualFps));
        sb.append(",\"jank_60_pct\":").append(PerfStats.fmt(jank60Pct));
        sb.append(",\"jank_30_pct\":").append(PerfStats.fmt(jank30Pct));
        sb.append(",\"frame_ms\":");
        frameStats.appendJson(sb);
        appendStageMeans(sb, sink);
        sb.append('}');
        return sb.toString();
    }

    private static String runTapScenario(LayoutlibRuntime rt, RecordingSink sink,
            long durationMs, int x, int y) throws InterruptedException {
        int taps = Math.max(4, (int) (durationMs / 120L));
        long startNs = System.nanoTime();
        for(int i = 0; i < taps; i++) {
            rt.dispatchTouch(RenderSession.TouchEventType.PRESS, x, y);
            Thread.sleep(25L);
            rt.dispatchTouch(RenderSession.TouchEventType.RELEASE, x, y);
            rt.waitForSessionIdle();
            Thread.sleep(20L);
        }
        double elapsedSec = Math.max(1e-6, (System.nanoTime() - startNs) / 1e9);

        PerfStats.Stats qStats = sink.queueWaitStats();
        PerfStats.Stats totalStats = sink.inputTotalStats();
        PerfStats.Stats dispStats = sink.inputDispatchStats();
        PerfStats.Stats renStats = sink.inputRenderStats();

        System.out.printf(Locale.US,
            "[bench] tap: taps=%d events=%d frames=%d changed=%d p50=%.2fms p95=%.2fms q_p95=%.2fms%n",
            taps, sink.inputCount, sink.frameCount, sink.inputChangedFrames,
            totalStats.p50Ms, totalStats.p95Ms, qStats.p95Ms);

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"taps\":").append(taps);
        sb.append(",\"elapsed_ms\":").append(PerfStats.fmt(elapsedSec * 1000.0));
        sb.append(",\"events\":").append(sink.inputCount);
        sb.append(",\"frames\":").append(sink.frameCount);
        sb.append(",\"changed_frames\":").append(sink.inputChangedFrames);
        sb.append(",\"dispatch_mean_ms\":").append(PerfStats.fmt(dispStats.meanMs));
        sb.append(",\"render_mean_ms\":").append(PerfStats.fmt(renStats.meanMs));
        sb.append(",\"queue_wait_ms\":");
        qStats.appendJson(sb);
        sb.append(",\"input_to_frame_ms\":");
        totalStats.appendJson(sb);
        sb.append('}');
        return sb.toString();
    }

    private static String runDragScenario(LayoutlibRuntime rt, RecordingSink sink,
            long durationMs, int w, int h, int targetHz, long periodNs) {
        int xMin = Math.max(16, (int) (w * 0.15));
        int xMax = Math.max(xMin + 20, (int) (w * 0.85));
        int yMin = Math.max(80, (int) (h * 0.25));
        int yMax = Math.max(yMin + 20, (int) (h * 0.75));
        int cx = (xMin + xMax) / 2;
        int cy = (yMin + yMax) / 2;
        int rx = (xMax - xMin) / 2;
        int ry = (yMax - yMin) / 2;

        long startNs = System.nanoTime();
        long endNs = startNs + durationMs * 1_000_000L;
        rt.dispatchTouch(RenderSession.TouchEventType.PRESS, cx + rx, cy);
        int sent = 1;
        long nextNs = startNs + periodNs;
        int step = 1;
        while(System.nanoTime() < endNs) {
            paceWaitUntil(nextNs);
            double angle = step * 0.22;
            int px = cx + (int) Math.round(rx * Math.cos(angle));
            int py = cy + (int) Math.round(ry * Math.sin(angle * 0.85));
            rt.dispatchTouch(RenderSession.TouchEventType.DRAG, px, py);
            sent++;
            step++;
            nextNs += periodNs;
        }
        long releaseSentNs = System.nanoTime();
        rt.dispatchTouch(RenderSession.TouchEventType.RELEASE, cx, cy);
        sent++;
        rt.waitForSessionIdle();
        long doneNs = System.nanoTime();

        double elapsedSec = Math.max(1e-6, (doneNs - startNs) / 1e9);
        double drainTailMs = (doneNs - releaseSentNs) / 1e6;
        double dragFps = sink.frameCount / elapsedSec;
        PerfStats.Stats qStats = sink.queueWaitStats();
        PerfStats.Stats totalStats = sink.inputTotalStats();

        System.out.printf(Locale.US,
            "[bench] drag_%dhz: sent=%d frames=%d changed=%d fps=%.1f q_p95=%.2fms in_p95=%.2fms tail=%.1fms%n",
            targetHz, sent, sink.frameCount, sink.inputChangedFrames, dragFps,
            qStats.p95Ms, totalStats.p95Ms, drainTailMs);

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"target_hz\":").append(targetHz);
        sb.append(",\"elapsed_ms\":").append(PerfStats.fmt(elapsedSec * 1000.0));
        sb.append(",\"events_sent\":").append(sent);
        sb.append(",\"frames_rendered\":").append(sink.frameCount);
        sb.append(",\"changed_frames\":").append(sink.inputChangedFrames);
        sb.append(",\"drag_fps\":").append(PerfStats.fmt(dragFps));
        sb.append(",\"drain_tail_ms\":").append(PerfStats.fmt(drainTailMs));
        sb.append(",\"queue_wait_ms\":");
        qStats.appendJson(sb);
        sb.append(",\"input_to_frame_ms\":");
        totalStats.appendJson(sb);
        sb.append('}');
        return sb.toString();
    }

    private static String runScrollScenario(LayoutlibRuntime rt, RecordingSink sink,
            long durationMs, int w, int h) {
        long periodNs = PerfStats.FRAME_BUDGET_30_NS;
        int sx = w / 2;
        int sy = h / 2;
        long startNs = System.nanoTime();
        long endNs = startNs + durationMs * 1_000_000L;
        long nextNs = startNs;
        int sent = 0;
        long lastSentNs = startNs;
        while(System.nanoTime() < endNs) {
            lastSentNs = System.nanoTime();
            rt.dispatchScroll(sx, sy, 1.5);
            sent++;
            nextNs += periodNs;
            paceWaitUntil(nextNs);
        }
        rt.waitForSessionIdle();
        long doneNs = System.nanoTime();

        double elapsedSec = Math.max(1e-6, (doneNs - startNs) / 1e9);
        double drainTailMs = (doneNs - lastSentNs) / 1e6;
        double scrollFps = sink.frameCount / elapsedSec;
        PerfStats.Stats qStats = sink.queueWaitStats();
        PerfStats.Stats totalStats = sink.inputTotalStats();

        System.out.printf(Locale.US,
            "[bench] scroll: sent=%d frames=%d changed=%d fps=%.1f q_p95=%.2fms in_p95=%.2fms tail=%.1fms%n",
            sent, sink.frameCount, sink.inputChangedFrames, scrollFps,
            qStats.p95Ms, totalStats.p95Ms, drainTailMs);

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"elapsed_ms\":").append(PerfStats.fmt(elapsedSec * 1000.0));
        sb.append(",\"events_sent\":").append(sent);
        sb.append(",\"frames_rendered\":").append(sink.frameCount);
        sb.append(",\"changed_frames\":").append(sink.inputChangedFrames);
        sb.append(",\"scroll_fps\":").append(PerfStats.fmt(scrollFps));
        sb.append(",\"drain_tail_ms\":").append(PerfStats.fmt(drainTailMs));
        sb.append(",\"queue_wait_ms\":");
        qStats.appendJson(sb);
        sb.append(",\"input_to_frame_ms\":");
        totalStats.appendJson(sb);
        sb.append('}');
        return sb.toString();
    }

    private static String runKeyScenario(LayoutlibRuntime rt, RecordingSink sink, long durationMs) {
        javax.swing.JPanel keySource = new javax.swing.JPanel();
        int chars = Math.max(8, (int) (durationMs / 60L));
        long periodNs = 50_000_000L;
        String alphabet = "abcdefghijkmnpqrstuvwxyz0123456789";

        long startNs = System.nanoTime();
        long nextNs = startNs;
        long lastSentNs = startNs;
        for(int i = 0; i < chars; i++) {
            char ch = alphabet.charAt(i % alphabet.length());
            int vk = KeyEvent.getExtendedKeyCodeForChar(ch);
            long nowMs = System.currentTimeMillis();
            lastSentNs = System.nanoTime();
            rt.dispatchKey(new KeyEvent(keySource, KeyEvent.KEY_PRESSED, nowMs, 0, vk, ch));
            rt.dispatchKey(new KeyEvent(keySource, KeyEvent.KEY_TYPED, nowMs, 0, KeyEvent.VK_UNDEFINED, ch));
            rt.dispatchKey(new KeyEvent(keySource, KeyEvent.KEY_RELEASED, nowMs, 0, vk, ch));
            nextNs += periodNs;
            if(i + 1 < chars) {
                paceWaitUntil(nextNs);
            }
        }
        rt.waitForSessionIdle();
        long doneNs = System.nanoTime();

        double elapsedSec = Math.max(1e-6, (doneNs - startNs) / 1e9);
        double drainTailMs = (doneNs - lastSentNs) / 1e6;
        double rendersPerEvent = sink.inputCount > 0 ? (sink.inputRenderCountSum / (double) sink.inputCount) : 0.0;
        PerfStats.Stats qStats = sink.queueWaitStats();
        PerfStats.Stats totalStats = sink.inputTotalStats();

        System.out.printf(Locale.US,
            "[bench] key: chars=%d dispatched=%d frames=%d renders/ev=%.2f changed=%d in_p95=%.2fms tail=%.1fms%n",
            chars, sink.inputCount, sink.frameCount, rendersPerEvent,
            sink.inputChangedFrames, totalStats.p95Ms, drainTailMs);

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"elapsed_ms\":").append(PerfStats.fmt(elapsedSec * 1000.0));
        sb.append(",\"chars_sent\":").append(chars);
        sb.append(",\"events_dispatched\":").append(sink.inputCount);
        sb.append(",\"frames_rendered\":").append(sink.frameCount);
        sb.append(",\"renders_per_event\":").append(PerfStats.fmt(rendersPerEvent));
        sb.append(",\"changed_frames\":").append(sink.inputChangedFrames);
        sb.append(",\"drain_tail_ms\":").append(PerfStats.fmt(drainTailMs));
        sb.append(",\"queue_wait_ms\":");
        qStats.appendJson(sb);
        sb.append(",\"input_to_frame_ms\":");
        totalStats.appendJson(sb);
        sb.append('}');
        return sb.toString();
    }

    private static String runResizeScenario(LayoutlibRuntime rt, RecordingSink sink, int origW, int origH) {
        if(!rt.isLauncherResizable()) {
            System.out.println("[bench] resize: skipped (resizable=false)");
            return "{\"skipped\":true,\"reason\":\"resizable=false\"}";
        }
        int[][] sizes = {
            {640, 760},
            {840, 863},
            {960, 680},
            {origW, origH}
        };
        long startNs = System.nanoTime();
        for(int[] sz : sizes) {
            rt.resize(sz[0], sz[1]);
            rt.waitForSessionIdle();
        }
        double elapsedMs = (System.nanoTime() - startNs) / 1e6;
        double rendersPerResize = sink.inputCount > 0 ? (sink.inputRenderCountSum / (double) sink.inputCount) : 0.0;
        PerfStats.Stats rStats = sink.inputTotalStats();

        System.out.printf(Locale.US,
            "[bench] resize: resizes=%d frames=%d renders/resize=%.1f p50=%.2fms max=%.2fms%n",
            sink.inputCount, sink.frameCount, rendersPerResize, rStats.p50Ms, rStats.maxMs);

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"skipped\":false");
        sb.append(",\"elapsed_ms\":").append(PerfStats.fmt(elapsedMs));
        sb.append(",\"resizes\":").append(sink.inputCount);
        sb.append(",\"frames_rendered\":").append(sink.frameCount);
        sb.append(",\"renders_per_resize\":").append(PerfStats.fmt(rendersPerResize));
        sb.append(",\"resize_ms\":");
        rStats.appendJson(sb);
        sb.append('}');
        return sb.toString();
    }

    private static void appendStageMeans(StringBuilder sb, RecordingSink sink) {
        sb.append(",\"stage_mean_ms\":{");
        sb.append("\"callbacks\":").append(PerfStats.fmt(sink.frameCbStats().meanMs));
        sb.append(",\"pre_render\":").append(PerfStats.fmt(sink.framePreStats().meanMs));
        sb.append(",\"render\":").append(PerfStats.fmt(sink.frameRenderStats().meanMs));
        sb.append(",\"post_render\":").append(PerfStats.fmt(sink.framePostStats().meanMs));
        sb.append(",\"extract\":").append(PerfStats.fmt(sink.frameExtractStats().meanMs));
        sb.append('}');
    }

    private static String buildBootJson(long createNs, long launchNs, long warmNs) {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"create_ms\":").append(PerfStats.fmt(createNs / 1e6));
        sb.append(",\"launch_ms\":").append(PerfStats.fmt(launchNs / 1e6));
        sb.append(",\"warmup_ms\":").append(PerfStats.fmt(warmNs / 1e6));
        sb.append(",\"total_boot_ms\":").append(PerfStats.fmt((createNs + launchNs) / 1e6));
        sb.append('}');
        return sb.toString();
    }

    private static String buildFullJson(File apkFile, LayoutlibRuntime rt, int w, int h,
            float density, long durationMs, long warmupMs, Map<String, String> scenarios) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"apk\": ").append(PerfStats.jsonStr(apkFile.getPath())).append(",\n");
        sb.append("  \"package\": ").append(PerfStats.jsonStr(rt.getPackageName())).append(",\n");
        sb.append("  \"label\": ").append(PerfStats.jsonStr(rt.getAppLabel())).append(",\n");
        sb.append("  \"width\": ").append(w).append(",\n");
        sb.append("  \"height\": ").append(h).append(",\n");
        sb.append("  \"density\": ").append(PerfStats.fmt(density)).append(",\n");
        sb.append("  \"resizable\": ").append(rt.isLauncherResizable()).append(",\n");
        sb.append("  \"gui_timer_ms\": ").append(LayoutlibWindow.CALLBACK_TIMER_MS).append(",\n");
        sb.append("  \"duration_ms\": ").append(durationMs).append(",\n");
        sb.append("  \"warmup_ms\": ").append(warmupMs).append(",\n");
        sb.append("  \"scenarios\": {\n");
        int idx = 0;
        for(Map.Entry<String, String> e : scenarios.entrySet()) {
            if(idx > 0) {
                sb.append(",\n");
            }
            sb.append("    ").append(PerfStats.jsonStr(e.getKey())).append(": ").append(e.getValue());
            idx++;
        }
        sb.append("\n  }\n");
        sb.append("}\n");
        return sb.toString();
    }

    private static void paceWaitUntil(long targetNs) {
        long rem = targetNs - System.nanoTime();
        if(rem <= 0L) {
            return;
        }
        if(rem > 2_000_000L) {
            try {
                Thread.sleep((rem - 1_200_000L) / 1_000_000L);
            } catch(InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        while(true) {
            long left = targetNs - System.nanoTime();
            if(left <= 0L) {
                break;
            }
            if(left > 150_000L) {
                LockSupport.parkNanos(left - 100_000L);
            } else {
                Thread.onSpinWait();
            }
        }
    }

    private static Set<String> parseScenarios(String raw) {
        Set<String> set = new LinkedHashSet<>();
        if(raw == null || raw.trim().isEmpty() || "all".equalsIgnoreCase(raw.trim())) {
            set.addAll(ALL_SCENARIOS);
            return set;
        }
        for(String part : raw.split(",")) {
            String s = part.trim().toLowerCase(Locale.ROOT);
            if(!s.isEmpty()) {
                set.add(s);
            }
        }
        return set;
    }

    private static Map<String, String> parseScenarioSetups(String[] args) {
        Map<String, String> map = new LinkedHashMap<>();
        for(int i = 0; i + 1 < args.length; i++) {
            if("--scenario-setup".equals(args[i])) {
                String val = args[++i];
                int eq = val.indexOf('=');
                if(eq > 0) {
                    String name = val.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    String steps = val.substring(eq + 1).trim();
                    map.put(name, steps);
                }
            }
        }
        return map;
    }

    private static int[] parseTapXy(String raw, int defX, int defY) {
        if(raw != null && !raw.isEmpty()) {
            String[] parts = raw.split(",");
            if(parts.length == 2) {
                return new int[] {
                    Integer.parseInt(parts[0].trim()),
                    Integer.parseInt(parts[1].trim())
                };
            }
        }
        return new int[] {defX, defY};
    }

    private static String parseStringFlag(String[] args, String flag) {
        for(int i = 0; i + 1 < args.length; i++) {
            if(flag.equals(args[i])) {
                return args[i + 1];
            }
        }
        return null;
    }

    private static int[] parseSizeFlag(String[] args, int defW, int defH) {
        String raw = parseStringFlag(args, "--size");
        if(raw != null) {
            String[] parts = raw.toLowerCase(Locale.ROOT).split("x");
            if(parts.length == 2) {
                return new int[] {Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim())};
            }
        }
        return new int[] {defW, defH};
    }

    private static float parseFloatFlag(String[] args, String flag, float defVal) {
        String raw = parseStringFlag(args, flag);
        if(raw != null && !raw.isEmpty()) {
            return Float.parseFloat(raw);
        }
        return defVal;
    }

    private static long parseLongFlag(String[] args, String flag, long defVal) {
        String raw = parseStringFlag(args, flag);
        if(raw != null && !raw.isEmpty()) {
            return Long.parseLong(raw);
        }
        return defVal;
    }

    private static final class RecordingSink implements PerfStats.Sink {
        private long[] frameCb = new long[256];
        private long[] framePre = new long[256];
        private long[] frameRender = new long[256];
        private long[] framePost = new long[256];
        private long[] frameExtract = new long[256];
        private long[] frameTotal = new long[256];
        int frameCount;
        int changedFrames;
        int jank60Count;
        int jank30Count;
        private BufferedImage prevFrame;

        private long[] queueWait = new long[256];
        private long[] inputDispatch = new long[256];
        private long[] inputCb = new long[256];
        private long[] inputRender = new long[256];
        private long[] inputTotal = new long[256];
        int inputCount;
        int inputChangedFrames;
        int inputRenderCountSum;
        private BufferedImage prevInputFrame;

        private long[] tickCb = new long[256];
        int tickCount;
        int tickRanCount;
        int tickRenderedCount;

        synchronized void reset(BufferedImage seedFrame) {
            frameCount = 0;
            changedFrames = 0;
            jank60Count = 0;
            jank30Count = 0;
            prevFrame = seedFrame;

            inputCount = 0;
            inputChangedFrames = 0;
            inputRenderCountSum = 0;
            prevInputFrame = seedFrame;

            tickCount = 0;
            tickRanCount = 0;
            tickRenderedCount = 0;
        }

        @Override
        public synchronized void onFrame(long callbacksNs, long preRenderNs, long renderNs,
                long postRenderNs, long extractNs, long totalNs, BufferedImage frame) {
            if(frameCount >= frameTotal.length) {
                int nextCap = frameTotal.length * 2;
                frameCb = Arrays.copyOf(frameCb, nextCap);
                framePre = Arrays.copyOf(framePre, nextCap);
                frameRender = Arrays.copyOf(frameRender, nextCap);
                framePost = Arrays.copyOf(framePost, nextCap);
                frameExtract = Arrays.copyOf(frameExtract, nextCap);
                frameTotal = Arrays.copyOf(frameTotal, nextCap);
            }
            frameCb[frameCount] = callbacksNs;
            framePre[frameCount] = preRenderNs;
            frameRender[frameCount] = renderNs;
            framePost[frameCount] = postRenderNs;
            frameExtract[frameCount] = extractNs;
            frameTotal[frameCount] = totalNs;
            frameCount++;
            if(totalNs > PerfStats.FRAME_BUDGET_60_NS) {
                jank60Count++;
            }
            if(totalNs > PerfStats.FRAME_BUDGET_30_NS) {
                jank30Count++;
            }
            if(frame != null) {
                if(PerfStats.frameChanged(prevFrame, frame)) {
                    changedFrames++;
                }
                prevFrame = frame;
            }
        }

        @Override
        public synchronized void onInput(String kind, long queueWaitNs, long dispatchNs,
                long callbacksNs, long renderNs, long totalNs, int renderCount, BufferedImage frame) {
            if(inputCount >= inputTotal.length) {
                int nextCap = inputTotal.length * 2;
                queueWait = Arrays.copyOf(queueWait, nextCap);
                inputDispatch = Arrays.copyOf(inputDispatch, nextCap);
                inputCb = Arrays.copyOf(inputCb, nextCap);
                inputRender = Arrays.copyOf(inputRender, nextCap);
                inputTotal = Arrays.copyOf(inputTotal, nextCap);
            }
            queueWait[inputCount] = queueWaitNs;
            inputDispatch[inputCount] = dispatchNs;
            inputCb[inputCount] = callbacksNs;
            inputRender[inputCount] = renderNs;
            inputTotal[inputCount] = totalNs;
            inputCount++;
            inputRenderCountSum += renderCount;
            if(frame != null) {
                if(PerfStats.frameChanged(prevInputFrame, frame)) {
                    inputChangedFrames++;
                }
                prevInputFrame = frame;
            }
        }

        @Override
        public synchronized void onTick(long callbacksNs, boolean ranCallbacks, boolean rendered) {
            if(tickCount >= tickCb.length) {
                tickCb = Arrays.copyOf(tickCb, tickCb.length * 2);
            }
            tickCb[tickCount++] = callbacksNs;
            if(ranCallbacks) {
                tickRanCount++;
            }
            if(rendered) {
                tickRenderedCount++;
            }
        }

        synchronized PerfStats.Stats frameCbStats() {
            return PerfStats.Stats.fromNanos(frameCb, frameCount);
        }

        synchronized PerfStats.Stats framePreStats() {
            return PerfStats.Stats.fromNanos(framePre, frameCount);
        }

        synchronized PerfStats.Stats frameRenderStats() {
            return PerfStats.Stats.fromNanos(frameRender, frameCount);
        }

        synchronized PerfStats.Stats framePostStats() {
            return PerfStats.Stats.fromNanos(framePost, frameCount);
        }

        synchronized PerfStats.Stats frameExtractStats() {
            return PerfStats.Stats.fromNanos(frameExtract, frameCount);
        }

        synchronized PerfStats.Stats frameTotalStats() {
            return PerfStats.Stats.fromNanos(frameTotal, frameCount);
        }

        synchronized PerfStats.Stats queueWaitStats() {
            return PerfStats.Stats.fromNanos(queueWait, inputCount);
        }

        synchronized PerfStats.Stats inputDispatchStats() {
            return PerfStats.Stats.fromNanos(inputDispatch, inputCount);
        }

        synchronized PerfStats.Stats inputRenderStats() {
            return PerfStats.Stats.fromNanos(inputRender, inputCount);
        }

        synchronized PerfStats.Stats inputTotalStats() {
            return PerfStats.Stats.fromNanos(inputTotal, inputCount);
        }

        synchronized PerfStats.Stats tickCbStats() {
            return PerfStats.Stats.fromNanos(tickCb, tickCount);
        }
    }
}
