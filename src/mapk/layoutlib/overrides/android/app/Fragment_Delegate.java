package android.app;

import android.content.Context;
import android.os.Bundle;
import com.android.layoutlib.bridge.android.BridgeContext;

public class Fragment_Delegate {
    static Fragment instantiate(Context context, String fname) {
        return instantiate(context, fname, null);
    }

    static Fragment instantiate(Context context, String fname, Bundle args) {
        try {
            return Fragment.instantiate_Original(context, fname, args);
        } catch(Fragment.InstantiationException e) {
            //fallback to layoutlib callback for raw BridgeContext or non-public constructors
            Context base = BridgeContext.getBaseContext(context);
            if(base instanceof BridgeContext) {
                try {
                    BridgeContext bc = (BridgeContext) base;
                    Object obj = bc.getLayoutlibCallback().loadView(fname, new Class[0], new Object[0]);
                    if(obj instanceof Fragment) {
                        Fragment f = (Fragment) obj;
                        if(args != null) {
                            args.setClassLoader(f.getClass().getClassLoader());
                            f.setArguments(args);
                        }
                        return f;
                    }
                } catch(Exception ignored) {
                }
            }
            throw e;
        }
    }
}
