import android.content.AttributionSource;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcelable;
import android.os.Process;
import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;

public final class ReconnectShizuku {
    private static final String EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER";

    public static void main(String[] args) {
        try {
            if (Process.myUid() != 2000) throw new SecurityException("Run this helper from ADB shell");
            Bundle reply = managerBinder();
            if (call("dev.omalauncher.shizuku", "sendBinder", reply) == null) {
                throw new IllegalStateException("Omalauncher rejected binder delivery");
            }
            System.out.println("Shizuku binder delivered to Omalauncher");
        } catch (Throwable error) {
            error.printStackTrace(System.out);
            System.exit(1);
        }
    }

    private static Bundle managerBinder() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Bundle reply = call("moe.shizuku.privileged.api.shizuku", "getBinder", new Bundle());
            if (reply != null) {
                reply.setClassLoader(ReconnectShizuku.class.getClassLoader());
                Parcelable container = reply.getParcelable(EXTRA_BINDER);
                if (container != null) {
                    for (Field field : container.getClass().getDeclaredFields()) {
                        if (IBinder.class.isAssignableFrom(field.getType())) {
                            field.setAccessible(true);
                            IBinder binder = (IBinder) field.get(container);
                            if (binder != null && binder.pingBinder()) return reply;
                        }
                    }
                }
            }
            Thread.sleep(200);
        }
        throw new IllegalStateException("Shizuku manager provided no live binder within 10 seconds");
    }

    private static Bundle call(String authority, String method, Bundle extras) throws Exception {
        Class<?> managerType = Class.forName("android.app.IActivityManager");
        Object manager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Object holder = managerType.getMethod(
            "getContentProviderExternal", String.class, int.class, IBinder.class, String.class
        ).invoke(manager, authority, 0, null, "omalauncher-shizuku-reconnect");
        if (holder == null) throw new IllegalStateException("Provider not found: " + authority);
        try {
            Object provider = holder.getClass().getField("provider").get(holder);
            AttributionSource source = new AttributionSource.Builder(Process.myUid())
                .setPackageName("com.android.shell").build();
            return (Bundle) Class.forName("android.content.IContentProvider").getMethod(
                "call", AttributionSource.class, String.class, String.class, String.class, Bundle.class
            ).invoke(provider, source, authority, method, null, extras);
        } finally {
            managerType.getMethod("removeContentProviderExternal", String.class, IBinder.class)
                .invoke(manager, authority, null);
        }
    }
}
