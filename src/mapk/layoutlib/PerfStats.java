package mapk.layoutlib;

import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class PerfStats {
    static final long FRAME_BUDGET_60_NS = 16_666_667L;
    static final long FRAME_BUDGET_30_NS = 33_333_333L;

    interface Sink {
        default void onFrame(long callbacksNs, long preRenderNs, long renderNs,
                long postRenderNs, long extractNs, long totalNs, BufferedImage frame) {
        }

        default void onInput(String kind, long queueWaitNs, long dispatchNs,
                long callbacksNs, long renderNs, long totalNs, int renderCount, BufferedImage frame) {
        }

        default void onTick(long callbacksNs, boolean ranCallbacks, boolean rendered) {
        }

        default void onPaint(long edtWaitNs, long paintNs, long blurNs) {
        }
    }

    static final class Stats {
        final int count;
        final double minMs;
        final double meanMs;
        final double p50Ms;
        final double p95Ms;
        final double p99Ms;
        final double maxMs;

        Stats(int count, double minMs, double meanMs, double p50Ms,
                double p95Ms, double p99Ms, double maxMs) {
            this.count = count;
            this.minMs = minMs;
            this.meanMs = meanMs;
            this.p50Ms = p50Ms;
            this.p95Ms = p95Ms;
            this.p99Ms = p99Ms;
            this.maxMs = maxMs;
        }

        static Stats fromNanos(long[] samples, int count) {
            if(samples == null || count < 1) {
                return new Stats(0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
            }
            int n = Math.min(count, samples.length);
            long[] sorted = Arrays.copyOf(samples, n);
            Arrays.sort(sorted);
            long sum = 0L;
            for(int i = 0; i < n; i++) {
                sum += sorted[i];
            }
            double mean = (sum / (double) n) / 1_000_000.0;
            return new Stats(
                n,
                sorted[0] / 1_000_000.0,
                mean,
                percentile(sorted, 0.50) / 1_000_000.0,
                percentile(sorted, 0.95) / 1_000_000.0,
                percentile(sorted, 0.99) / 1_000_000.0,
                sorted[n - 1] / 1_000_000.0
            );
        }

        private static long percentile(long[] sorted, double p) {
            int n = sorted.length;
            if(n < 1) {
                return 0L;
            }
            int idx = (int) Math.ceil(p * n) - 1;
            if(idx < 0) {
                idx = 0;
            } else if(idx >= n) {
                idx = n - 1;
            }
            return sorted[idx];
        }

        void appendJson(StringBuilder sb) {
            sb.append('{');
            sb.append("\"count\":").append(count);
            sb.append(",\"min\":").append(fmt(minMs));
            sb.append(",\"mean\":").append(fmt(meanMs));
            sb.append(",\"p50\":").append(fmt(p50Ms));
            sb.append(",\"p95\":").append(fmt(p95Ms));
            sb.append(",\"p99\":").append(fmt(p99Ms));
            sb.append(",\"max\":").append(fmt(maxMs));
            sb.append('}');
        }
    }

    static boolean frameChanged(BufferedImage prev, BufferedImage curr) {
        if(prev == null || curr == null) {
            return curr != null;
        }
        int w = curr.getWidth();
        int h = curr.getHeight();
        if(prev.getWidth() != w || prev.getHeight() != h) {
            return true;
        }
        DataBuffer dbPrev = prev.getRaster().getDataBuffer();
        DataBuffer dbCurr = curr.getRaster().getDataBuffer();
        if(dbPrev instanceof DataBufferInt pInt && dbCurr instanceof DataBufferInt cInt) {
            int[] a = pInt.getData();
            int[] b = cInt.getData();
            int len = Math.min(a.length, b.length);
            if(a.length != b.length) {
                return true;
            }
            for(int i = 0; i < len; i += 64) {
                if(a[i] != b[i]) {
                    return true;
                }
            }
            return len > 0 && a[len - 1] != b[len - 1];
        }
        for(int y = 0; y < h; y += 8) {
            for(int x = 0; x < w; x += 8) {
                if(prev.getRGB(x, y) != curr.getRGB(x, y)) {
                    return true;
                }
            }
        }
        return false;
    }

    static String fmt(double val) {
        return String.format(Locale.US, "%.2f", val);
    }

    static String jsonStr(String s) {
        if(s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(s.length() + 4);
        sb.append('"');
        for(int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch(c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\b':
                    sb.append("\\b");
                    break;
                case '\f':
                    sb.append("\\f");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if(c < 0x20) {
                        sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        sb.append('"');
        return sb.toString();
    }

    static final class LiveReporter implements Sink {
        private final ScheduledExecutorService scheduler;
        private int frames;
        private int jank60;
        private long frameSumNs;
        private long renderSumNs;
        private long extractSumNs;
        private long frameMaxNs;

        private int inputs;
        private long inputSumNs;
        private long inputMaxNs;
        private long queueWaitSumNs;

        private int paints;
        private long edtWaitSumNs;
        private long paintSumNs;
        private long blurSumNs;

        LiveReporter() {
            this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "mapk-perf-reporter");
                t.setDaemon(true);
                return t;
            });
            this.scheduler.scheduleAtFixedRate(this::flushWindow, 1000L, 1000L, TimeUnit.MILLISECONDS);
        }

        void stop() {
            scheduler.shutdownNow();
            flushWindow();
        }

        @Override
        public synchronized void onFrame(long callbacksNs, long preRenderNs, long renderNs,
                long postRenderNs, long extractNs, long totalNs, BufferedImage frame) {
            frames++;
            frameSumNs += totalNs;
            renderSumNs += renderNs;
            extractSumNs += extractNs;
            if(totalNs > FRAME_BUDGET_60_NS) {
                jank60++;
            }
            if(totalNs > frameMaxNs) {
                frameMaxNs = totalNs;
            }
        }

        @Override
        public synchronized void onInput(String kind, long queueWaitNs, long dispatchNs,
                long callbacksNs, long renderNs, long totalNs, int renderCount, BufferedImage frame) {
            inputs++;
            inputSumNs += totalNs;
            queueWaitSumNs += queueWaitNs;
            if(totalNs > inputMaxNs) {
                inputMaxNs = totalNs;
            }
        }

        @Override
        public synchronized void onPaint(long edtWaitNs, long paintNs, long blurNs) {
            paints++;
            edtWaitSumNs += edtWaitNs;
            paintSumNs += paintNs;
            blurSumNs += blurNs;
        }

        private void flushWindow() {
            int f;
            int j;
            long fSum;
            long rSum;
            long eSum;
            long fMax;
            int inp;
            long iSum;
            long iMax;
            long qSum;
            int p;
            long ewSum;
            long pSum;
            long bSum;

            synchronized(this) {
                if(frames < 1 && inputs < 1 && paints < 1) {
                    return;
                }
                f = frames;
                j = jank60;
                fSum = frameSumNs;
                rSum = renderSumNs;
                eSum = extractSumNs;
                fMax = frameMaxNs;
                inp = inputs;
                iSum = inputSumNs;
                iMax = inputMaxNs;
                qSum = queueWaitSumNs;
                p = paints;
                ewSum = edtWaitSumNs;
                pSum = paintSumNs;
                bSum = blurSumNs;

                frames = 0;
                jank60 = 0;
                frameSumNs = 0L;
                renderSumNs = 0L;
                extractSumNs = 0L;
                frameMaxNs = 0L;
                inputs = 0;
                inputSumNs = 0L;
                inputMaxNs = 0L;
                queueWaitSumNs = 0L;
                paints = 0;
                edtWaitSumNs = 0L;
                paintSumNs = 0L;
                blurSumNs = 0L;
            }

            StringBuilder sb = new StringBuilder("[perf]");
            if(f > 0) {
                sb.append(String.format(Locale.US,
                    " fps=%d avg=%.2fms max=%.2fms render=%.2fms extract=%.2fms jank60=%d",
                    f,
                    (fSum / (double) f) / 1e6,
                    fMax / 1e6,
                    (rSum / (double) f) / 1e6,
                    (eSum / (double) f) / 1e6,
                    j));
            }
            if(inp > 0) {
                sb.append(String.format(Locale.US,
                    " | inputs=%d in_avg=%.2fms in_max=%.2fms q_avg=%.2fms",
                    inp,
                    (iSum / (double) inp) / 1e6,
                    iMax / 1e6,
                    (qSum / (double) inp) / 1e6));
            }
            if(p > 0) {
                sb.append(String.format(Locale.US,
                    " | edt_wait=%.2fms paint=%.2fms blur=%.2fms",
                    (ewSum / (double) p) / 1e6,
                    (pSum / (double) p) / 1e6,
                    (bSum / (double) p) / 1e6));
            }
            System.out.println(sb.toString());
        }
    }
}
