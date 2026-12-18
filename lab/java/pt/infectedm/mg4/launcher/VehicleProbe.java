package pt.infectedm.mg4.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.Map;

/** One snapshot on a worker thread. Use only the SWI69 getters used by VehicleClient. */
final class VehicleProbe {
    private final Context context;
    private final Map<String, String> rows;
    private static final String ADAPTER = "com.saicmotor.caradapter";
    private static final String HUB = "com.saicmotor.carapi.ICarAdapterService";

    VehicleProbe(Context context, Map<String, String> rows) {
        this.context = context;
        this.rows = rows;
    }

    private String error(Throwable e) {
        while (e.getCause() != null && e.getCause() != e) e = e.getCause();
        if (e instanceof SecurityException) return context.getString(R.string.blocked);
        if (e instanceof ClassNotFoundException) return context.getString(R.string.missing);
        return e.getClass().getSimpleName();
    }

    private static final class Link implements ServiceConnection {
        final CountDownLatch connected = new CountDownLatch(1);
        volatile IBinder binder;
        public void onServiceConnected(ComponentName name, IBinder service) {
            binder = service;
            connected.countDown();
        }
        public void onServiceDisconnected(ComponentName name) { binder = null; }
        public void onNullBinding(ComponentName name) { connected.countDown(); }
        boolean await() throws InterruptedException {
            return connected.await(3, TimeUnit.SECONDS) && binder != null;
        }
    }

    void read() {
        String firmware = "";
        try {
            firmware = (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class)
                    .invoke(null, "ro.build.mt2712.version");
        } catch (Exception ignored) {}
        boolean supported = firmware.startsWith("SWI69-") || (firmware.isEmpty() &&
                context.getPackageManager().resolveContentProvider(ADAPTER + ".featureprovider", 0) != null);
        rows.put("Firmware", supported ? (firmware.isEmpty() ? "SWI69 · FeatureProvider" : firmware)
                : context.getString(R.string.unsupported));
        if (!supported) return;
        Link conn = new Link();
        boolean bound = false;
        try {
            Intent i = new Intent(ADAPTER + ".CarAdapterService").setPackage(ADAPTER);
            bound = context.bindService(i, conn, Context.BIND_AUTO_CREATE);
            if (bound && conn.await()) {
                IBinder hub = conn.binder;
                if (!HUB.equals(hub.getInterfaceDescriptor())) throw new RemoteException("Unexpected service");
                rows.put("CarAdapter", "OK");
                getter(hub, 11, "carstate.ICarStateService", 8, "READY");
                getter(hub, 11, "carstate.ICarStateService", 5, "Gear");
                getter(hub, 4, "ev.ICarEvService", 3, "BMS · SOC");
                getter(hub, 7, "hvac.ICarHvacService", 6, "HVAC · Power");
                getter(hub, 7, "hvac.ICarHvacService", 20, "HVAC · Fan");
                getter(hub, 8, "vs.ICarVehicleSettingService", 153, "ACC / TJA");
                getter(hub, 8, "vs.ICarVehicleSettingService", 31, "LKA");
                getter(hub, 8, "vs.ICarVehicleSettingService", 163, "One Pedal");
            } else rows.put("CarAdapter", context.getString(bound ? R.string.timeout : R.string.missing));
        } catch (Exception e) {
            rows.put("CarAdapter", error(e));
        } finally {
            if (bound) context.unbindService(conn);
        }
        properties();
    }

    private void getter(IBinder hub, int id, String suffix, int code, String label) {
        Parcel query = Parcel.obtain(), service = Parcel.obtain(), request = Parcel.obtain(), reply = Parcel.obtain();
        try {
            query.writeInterfaceToken(HUB);
            query.writeInt(id);
            if (!hub.transact(1, query, service, 0)) throw new RemoteException();
            service.readException();
            IBinder b = service.readStrongBinder();
            String descriptor = "com.saicmotor.carapi." + suffix;
            if (b == null || !descriptor.equals(b.getInterfaceDescriptor())) {
                rows.put(label, context.getString(R.string.missing));
                return;
            }
            request.writeInterfaceToken(descriptor);
            if (!b.transact(code, request, reply, 0)) throw new RemoteException();
            reply.readException();
            if (reply.dataAvail() < 4) throw new RemoteException();
            int raw = reply.readInt();
            String value = String.valueOf(raw);
            if (id == 8 && code == 153) value = raw == 1 ? "ACC" : raw == 2 ? "TJA" : raw == 4 ? "OFF" : value;
            rows.put(label, value);
        } catch (Exception e) {
            rows.put(label, error(e));
        } finally {
            query.recycle(); service.recycle(); request.recycle(); reply.recycle();
        }
    }

    private void properties() {
        Object car = null;
        try {
            Class<?> type = Class.forName("android.car.Car");
            Link link = new Link();
            car = type.getMethod("createCar", Context.class, ServiceConnection.class).invoke(null, context, link);
            type.getMethod("connect").invoke(car);
            if (!link.await()) {
                rows.put("CarService", context.getString(R.string.timeout));
                return;
            }
            Object manager = type.getMethod("getCarManager", String.class).invoke(car, "property");
            if (manager == null) {
                rows.put("CarService", context.getString(R.string.missing));
                return;
            }
            // Match the API 28 getters in CarProps. A missing property is not a zero reading.
            Map<Integer, Integer> areas = new java.util.HashMap<>();
            for (Object cfg : (java.util.List<?>) manager.getClass().getMethod("getPropertyList").invoke(manager)) {
                int id = (Integer) cfg.getClass().getMethod("getPropertyId").invoke(cfg);
                int[] zones = (int[]) cfg.getClass().getMethod("getAreaIds").invoke(cfg);
                areas.put(id, zones == null || zones.length == 0 ? 0 : zones[0]);
            }
            rows.put("CarService", "OK");
            String[] names = {"Drive mode", "Regen", "TPMS FL", "TPMS FR", "TPMS RL", "TPMS RR", "Speed (m/s)"};
            int[] ids = {0x2140a17c, 0x2140a191, 557847891, 557847892, 557847893, 557847894, 291504647};
            for (int i = 0; i < ids.length; i++) {
                if (!areas.containsKey(ids[i])) {
                    rows.put(names[i], context.getString(R.string.missing));
                    continue;
                }
                try {
                    String method = ids[i] == 291504647 ? "getFloatProperty" : "getIntProperty";
                    Object value = manager.getClass().getMethod(method, int.class, int.class)
                            .invoke(manager, ids[i], areas.get(ids[i]));
                    rows.put(names[i], String.valueOf(value));
                } catch (Exception e) {
                    rows.put(names[i], error(e));
                }
            }
        } catch (Exception e) {
            rows.put("CarService", error(e));
        } finally {
            if (car != null) try { car.getClass().getMethod("disconnect").invoke(car); } catch (Exception ignored) {}
        }
    }
}
