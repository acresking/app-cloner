package top.niunaijun.blackbox.fake.delegate;

import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.Intent;
import android.os.IBinder;
import android.os.RemoteException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import black.android.app.BRIServiceConnectionO;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class ServiceConnectionDelegate extends IServiceConnection.Stub {
    private static final Map<IBinder, ServiceConnectionDelegate> sServiceConnectDelegate = new HashMap<>();
    private final IServiceConnection mConn;
    private final ComponentName mComponentName;

    private ServiceConnectionDelegate(IServiceConnection mConn, ComponentName targetComponent) {
        this.mConn = mConn;
        this.mComponentName = targetComponent;
    }

    public static ServiceConnectionDelegate getDelegate(IBinder iBinder) {
        return sServiceConnectDelegate.get(iBinder);
    }

    public static IServiceConnection createProxy(IServiceConnection base, Intent intent) {
        final IBinder iBinder = base.asBinder();
        ServiceConnectionDelegate delegate = sServiceConnectDelegate.get(iBinder);
        if (delegate == null) {
            try {
                iBinder.linkToDeath(new IBinder.DeathRecipient() {
                    @Override
                    public void binderDied() {
                        sServiceConnectDelegate.remove(iBinder);
                        iBinder.unlinkToDeath(this, 0);
                    }
                }, 0);
            } catch (RemoteException e) {
                e.printStackTrace();
            }
            delegate = new ServiceConnectionDelegate(base, intent.getComponent());
            sServiceConnectDelegate.put(iBinder, delegate);
        }
        return delegate;
    }

    @Override
    public void connected(ComponentName name, IBinder service) throws RemoteException {
        connected(name, service, false);
    }

    public void connected(ComponentName name, IBinder service, boolean dead) throws RemoteException {
        if (BuildCompat.isOreo()) {
            BRIServiceConnectionO.get(mConn).connected(mComponentName, service, dead);
        } else {
            mConn.connected(name, service);
        }
    }

    /**
     * Newer Android versions call connected(name, service, IBinderSession, dead). Without this
     * overload the framework hits an AbstractMethodError and the process (e.g. Google Play
     * services) crashes a few seconds after start.
     */
    public void connected(ComponentName name, IBinder service, android.app.IBinderSession session, boolean dead)
            throws RemoteException {
        Method target = findConnectedWithSession(mConn.getClass());
        if (target != null) {
            try {
                target.setAccessible(true);
                target.invoke(mConn, mComponentName, service, session, dead);
                return;
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RemoteException) throw (RemoteException) cause;
                Slog.w("ServiceConnectionDelegate", "connected() failed: " + cause);
                return;
            } catch (Throwable t) {
                Slog.w("ServiceConnectionDelegate", "connected() reflection failed: " + t);
            }
        }
        try {
            connected(name, service, dead);
        } catch (Throwable t) {
            Slog.w("ServiceConnectionDelegate", "connected() fallback failed: " + t);
        }
    }

    private static Method findConnectedWithSession(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if ("connected".equals(m.getName()) && m.getParameterTypes().length == 4) {
                    return m;
                }
            }
        }
        return null;
    }
}
