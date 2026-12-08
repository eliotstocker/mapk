package mapk.layoutlib;

import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;

public final class ConnectivityBridge {
    private static final Network ACTIVE_NETWORK = new Network(100);
    private static final NetworkCapabilities WIFI_CAPS = new NetworkCapabilities()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    @SuppressWarnings("deprecation")
    private static final NetworkInfo WIFI_INFO = createWifiInfo();

    private ConnectivityBridge() {
    }

    @SuppressWarnings("deprecation")
    private static NetworkInfo createWifiInfo() {
        NetworkInfo info = new NetworkInfo(-1, 0, "WIFI", "");
        info.setIsAvailable(true);
        info.setDetailedState(NetworkInfo.DetailedState.CONNECTED, null, null);
        return info;
    }

    public static Network getActiveNetwork() {
        return ACTIVE_NETWORK;
    }

    public static Network[] getAllNetworks() {
        return new Network[] {ACTIVE_NETWORK};
    }

    public static NetworkCapabilities getNetworkCapabilities() {
        return WIFI_CAPS;
    }

    @SuppressWarnings("deprecation")
    public static NetworkInfo getActiveNetworkInfo() {
        return WIFI_INFO;
    }

    @SuppressWarnings("deprecation")
    public static NetworkInfo[] getAllNetworkInfo() {
        return new NetworkInfo[] {WIFI_INFO};
    }

    public static boolean isActiveNetworkMetered() {
        return false;
    }
}
