package android.text;

import java.util.Iterator;

public class TextUtils {
    public static boolean isEmpty(CharSequence str) {
        return str == null || str.length() < 1;
    }

    public static boolean equals(CharSequence a, CharSequence b) {
        if(a == b) {
            return true;
        }
        if(a != null && b != null && a.length() == b.length()) {
            if(a instanceof String && b instanceof String) {
                return a.equals(b);
            }
            for(int i = 0; i < a.length(); i++) {
                if(a.charAt(i) != b.charAt(i)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    public static String join(CharSequence delimiter, Object[] tokens) {
        StringBuilder sb = new StringBuilder();
        for(int i = 0; i < tokens.length; i++) {
            if(i > 0) {
                sb.append(delimiter);
            }
            sb.append(tokens[i]);
        }
        return sb.toString();
    }

    public static String join(CharSequence delimiter, Iterable tokens) {
        StringBuilder sb = new StringBuilder();
        Iterator<?> it = tokens.iterator();
        if(it.hasNext()) {
            sb.append(it.next());
            while(it.hasNext()) {
                sb.append(delimiter);
                sb.append(it.next());
            }
        }
        return sb.toString();
    }
}
