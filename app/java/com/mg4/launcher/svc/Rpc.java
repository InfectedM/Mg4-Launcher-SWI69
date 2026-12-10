package com.mg4.launcher.svc;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Hand-written binder calls to the SAIC services: same protocol as the generated AIDL proxies
 * (interface token + arguments, then readException + result), without depending on their classes.
 */
public final class Rpc {
    private Rpc() {}

    /** Writes the call arguments into the parcel. */
    public interface Args {
        void write(Parcel p);
    }

    /** Reads the result from the reply parcel. */
    public interface Reader<T> {
        T read(Parcel p);
    }

    public static final Args NONE = p -> {};

    public static <T> T call(IBinder b, String descriptor, int code, Args args, Reader<T> reader)
            throws RemoteException {
        if (b == null) throw new RemoteException("binder unavailable");
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        // phase 5 (upstream 0.5.4): the black box records the radio service calls and the commands to the car services
        // (calls without a result to read): service, code, outcome, milliseconds
        String box = boxName(descriptor, reader == null);
        long t0 = box != null ? android.os.SystemClock.uptimeMillis() : 0;
        boolean ok = false;
        try {
            data.writeInterfaceToken(descriptor);
            if (args != null) args.write(data);
            b.transact(code, data, reply, 0);
            reply.readException();
            T out = reader == null ? null : reader.read(reply);
            ok = true;
            return out;
        } finally {
            reply.recycle();
            data.recycle();
            if (box != null) BlackBox.call(box, code, ok, android.os.SystemClock.uptimeMillis() - t0);
        }
    }

    private static final String RADIO = "com.android.car.radio.service.IRadioManager";

    /** Short name for the black box, null if the call is not recorded (reads of the car services). */
    static String boxName(String descriptor, boolean command) {
        if (RADIO.equals(descriptor)) return "radio";
        if (!command || descriptor == null || !descriptor.startsWith("com.saicmotor.carapi.")) return null;
        return "car " + descriptor.substring(descriptor.lastIndexOf('.') + 1);
    }

    public static void call(IBinder b, String descriptor, int code, Args args) throws RemoteException {
        call(b, descriptor, code, args, null);
    }

    public static int callInt(IBinder b, String descriptor, int code) throws RemoteException {
        Integer v = call(b, descriptor, code, NONE, Parcel::readInt);
        return v == null ? 0 : v;
    }

    public static float callFloat(IBinder b, String descriptor, int code) throws RemoteException {
        Float v = call(b, descriptor, code, NONE, Parcel::readFloat);
        return v == null ? 0f : v;
    }

    public static boolean callBool(IBinder b, String descriptor, int code) throws RemoteException {
        Integer v = call(b, descriptor, code, NONE, Parcel::readInt);
        return v != null && v != 0;
    }

    public static String callString(IBinder b, String descriptor, int code) throws RemoteException {
        return call(b, descriptor, code, NONE, Parcel::readString);
    }

    public static IBinder callBinder(IBinder b, String descriptor, int code, Args args) throws RemoteException {
        return call(b, descriptor, code, args, Parcel::readStrongBinder);
    }

    /** Reads a Parcelable returned with the AIDL convention (int 0 = null). */
    public static <T> T readNullable(Parcel p, Reader<T> body) {
        return p.readInt() != 0 ? body.read(p) : null;
    }
}
