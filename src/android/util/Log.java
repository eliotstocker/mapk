package android.util;

import java.io.PrintWriter;
import java.io.StringWriter;

public final class Log {
    public static final int VERBOSE = 2;
    public static final int DEBUG = 3;
    public static final int INFO = 4;
    public static final int WARN = 5;
    public static final int ERROR = 6;

    private Log() {
    }

    public static int v(String tag, String msg) {
        return println("V", tag, msg, null);
    }

    public static int d(String tag, String msg) {
        return println("D", tag, msg, null);
    }

    public static int i(String tag, String msg) {
        return println("I", tag, msg, null);
    }

    public static int w(String tag, String msg) {
        return println("W", tag, msg, null);
    }

    public static int w(String tag, String msg, Throwable tr) {
        return println("W", tag, msg, tr);
    }

    public static int e(String tag, String msg) {
        return println("E", tag, msg, null);
    }

    public static int e(String tag, String msg, Throwable tr) {
        return println("E", tag, msg, tr);
    }

    public static String getStackTraceString(Throwable tr) {
        if(tr == null) {
            return "";
        }
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        tr.printStackTrace(pw);
        pw.flush();
        return sw.toString();
    }

    private static int println(String level, String tag, String msg, Throwable tr) {
        System.out.println("[" + level + "/" + tag + "] " + msg);
        if(tr != null) {
            tr.printStackTrace(System.out);
        }
        return 0;
    }
}
