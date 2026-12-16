package com.github.meatcar.splitvoice;

import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;

/** Creates RouteService by name and calls inspect over its Binder, as Shizuku does. Prints PASS or a stack trace. */
public final class RouteServiceProbe {
    static final String PASS = "RouteServiceProbe PASS";
    private static final String SERVICE = "com.github.meatcar.splitvoice.RouteService";
    private static final String INTERFACE = "com.github.meatcar.splitvoice.IRouteService";
    // NOTE: AIDL offsets explicit method IDs by FIRST_CALL_TRANSACTION
    private static final int INSPECT = IBinder.FIRST_CALL_TRANSACTION + 1;

    // NOTE: framework classes only; app classes come from the APK under test, which R8 can shrink
    public static void main(String[] args) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            IBinder service = (IBinder) Class.forName(SERVICE).getConstructor().newInstance();
            data.writeInterfaceToken(INTERFACE);
            data.writeBoolean(true);
            if (!service.transact(INSPECT, data, reply, 0)) throw new IllegalStateException("inspect not handled");
            reply.readException();
            Bundle result = reply.readTypedObject(Bundle.CREATOR);
            if (result == null || !result.getBoolean("ok")) {
                throw new IllegalStateException("inspect failed: " + (result == null ? null : result.getString("message")));
            }
            System.out.println(PASS);
        } catch (Throwable failure) {
            failure.printStackTrace(System.out);
        } finally {
            data.recycle();
            reply.recycle();
        }
        // NOTE: app_process waits for binder threads, which never stop; exit explicitly
        System.exit(0);
    }
}
