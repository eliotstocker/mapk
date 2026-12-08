package android.bluetooth;

import android.content.Context;
import java.util.Collections;
import java.util.List;

public class BluetoothManager {
    public BluetoothManager(Context context) {
    }

    public BluetoothAdapter getAdapter() {
        return null;
    }

    public int getConnectionState(BluetoothDevice device, int profile) {
        return 0;
    }

    public List<BluetoothDevice> getConnectedDevices(int profile) {
        return Collections.emptyList();
    }

    public List<BluetoothDevice> getDevicesMatchingConnectionStates(int profile, int[] states) {
        return Collections.emptyList();
    }

    public BluetoothGattServer openGattServer(Context context, BluetoothGattServerCallback callback) {
        return null;
    }

    public BluetoothGattServer openGattServer(Context context, BluetoothGattServerCallback callback,
            boolean eattSupport) {
        return null;
    }

    public BluetoothGattServer openGattServer(Context context, BluetoothGattServerCallback callback,
            int transport) {
        return null;
    }

    public BluetoothGattServer openGattServer(Context context, BluetoothGattServerCallback callback,
            int transport, boolean eattSupport) {
        return null;
    }
}
