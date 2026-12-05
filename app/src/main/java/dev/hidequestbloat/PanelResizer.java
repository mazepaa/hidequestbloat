package dev.hidequestbloat;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.Log;

/**
 * Resizes this app's own panel through the shell's private resize service.
 *
 * <p>Horizon OS picks a default 2D window size per launch and creates a fresh record every
 * time, so the size cannot be stored ahead. The shell exposes
 * {@code com.oculus.vrshell.privateipc.IResizeIPCService}, the same call System UX uses to
 * resize its dock, and that is what this class invokes with the panel's
 * {@code VolumetricWindowToken}.
 */
final class PanelResizer {

    private static final String TAG = "HideQuestBloat/Resize";
    private static final String DESCRIPTOR = "com.oculus.vrshell.privateipc.IResizeIPCService";
    private static final int TRANSACTION_RESIZE = 0x65;
    private static final String SHELL_PACKAGE = "com.oculus.vrshell";

    private static IBinder binder;
    private static boolean binding;
    private static Context appContext;
    private static ServiceConnection connection;
    private static int pendingWidth = -1;
    private static int pendingHeight = -1;
    private static java.lang.ref.WeakReference<Activity> owner;
    private static int deadRetries;

    private PanelResizer() {}

    /** Binds early so the first resize does not have to wait for the service. */
    static synchronized void prebind(Context context) {
        if (appContext == null) {
            Context app = context.getApplicationContext();
            appContext = app != null ? app : context;
        }
        if (binder != null && binder.isBinderAlive()) return;
        bind();
    }

    /** Asks the shell to resize the panel owned by {@code activity}. */
    static synchronized void request(Activity activity, int width, int height) {
        if (activity == null || width <= 0 || height <= 0) return;
        owner = new java.lang.ref.WeakReference<>(activity);
        pendingWidth = width;
        pendingHeight = height;
        if (appContext == null) {
            Context app = activity.getApplicationContext();
            appContext = app != null ? app : activity;
        }
        if (binder != null && binder.isBinderAlive()) {
            flush();
            return;
        }
        bind();
    }

    private static void bind() {
        if (binding || appContext == null) return;
        binding = true;
        try {
            if (connection != null) {
                try {
                    appContext.unbindService(connection);
                } catch (Throwable ignored) {
                    // the old service process is gone
                }
                connection = null;
            }
            Intent intent = new Intent(DESCRIPTOR);
            intent.setPackage(SHELL_PACKAGE);
            connection = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder service) {
                    synchronized (PanelResizer.class) {
                        binder = service;
                        binding = false;
                    }
                    Log.i(TAG, "resize service connected");
                    flush();
                }

                @Override public void onServiceDisconnected(ComponentName name) {
                    synchronized (PanelResizer.class) {
                        binder = null;
                    }
                    Log.w(TAG, "resize service disconnected, will reconnect");
                }
            };
            boolean ok = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE);
            if (!ok) {
                binding = false;
                Log.w(TAG, "bindService returned false");
            }
        } catch (Throwable t) {
            binding = false;
            Log.e(TAG, "bind failed", t);
        }
    }

    private static void flush() {
        final Activity activity;
        final IBinder service;
        final int width;
        final int height;
        synchronized (PanelResizer.class) {
            activity = owner != null ? owner.get() : null;
            service = binder;
            width = pendingWidth;
            height = pendingHeight;
        }
        if (activity == null || service == null || width <= 0 || height <= 0) return;

        new Thread(() -> {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                Object token = volumetricToken(activity);
                if (!(token instanceof Parcelable)) {
                    Log.w(TAG, "no VolumetricWindowToken (" + token + ")");
                    return;
                }
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(1);
                ((Parcelable) token).writeToParcel(data, 0);
                data.writeInt(width);
                data.writeInt(height);
                boolean ok = service.transact(TRANSACTION_RESIZE, data, reply, 0);
                reply.readException();
                Log.i(TAG, "resize " + width + "x" + height + " sent, transact=" + ok);
                synchronized (PanelResizer.class) {
                    deadRetries = 0;
                }
            } catch (DeadObjectException dead) {
                boolean retry;
                synchronized (PanelResizer.class) {
                    if (binder == service) binder = null;
                    retry = deadRetries++ < 3;
                }
                Log.w(TAG, "shell binder died, rebinding (retry=" + retry + ")");
                if (retry) {
                    synchronized (PanelResizer.class) {
                        bind();
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "resize IPC failed", t);
            } finally {
                reply.recycle();
                data.recycle();
            }
        }, "hqb-resize").start();
    }

    /** Horizon OS exposes the panel token through the platform ActivityExt helper. */
    private static Object volumetricToken(Activity activity) throws Throwable {
        Class<?> ext = Class.forName("horizonos.app.ActivityExt", false,
                activity.getClassLoader());
        for (java.lang.reflect.Method m : ext.getDeclaredMethods()) {
            if (!m.getName().equals("getVolumetricWindowToken")) continue;
            if (m.getParameterTypes().length != 1) continue;
            if (!m.getParameterTypes()[0].isAssignableFrom(activity.getClass())) continue;
            m.setAccessible(true);
            return m.invoke(null, activity);
        }
        throw new NoSuchMethodException("ActivityExt.getVolumetricWindowToken");
    }
}
