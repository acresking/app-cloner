package top.niunaijun.blackbox.fake.service;

import android.os.IBinder;

import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;

/**
 * Safety Center (Android 13+) needs privileged permissions the host does not have. Google Play
 * services calls it on start-up and crashed with a SecurityException; answer "not enabled" instead.
 */
public class ISafetyCenterManagerProxy extends BinderInvocationStub {
    private static final String NAME = "safety_center";

    public ISafetyCenterManagerProxy() {
        super(BRServiceManager.get().getService(NAME));
    }

    public static boolean isAvailable() {
        try {
            return android.os.Build.VERSION.SDK_INT >= 33 && BRServiceManager.get().getService(NAME) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    protected Object getWho() {
        try {
            IBinder binder = BRServiceManager.get().getService(NAME);
            Class<?> stub = Class.forName("android.safetycenter.ISafetyCenterManager$Stub");
            return stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(NAME);
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("isSafetyCenterEnabled", false));
        addMethodHook(new ValueMethodProxy("getSafetySourceData", null));
        addMethodHook(new ValueMethodProxy("getSafetyCenterConfig", null));
        addMethodHook(new ValueMethodProxy("getSafetyCenterData", null));
        addMethodHook(new Swallow("setSafetySourceData"));
        addMethodHook(new Swallow("reportSafetySourceError"));
        addMethodHook(new Swallow("addOnSafetyCenterDataChangedListener"));
        addMethodHook(new Swallow("removeOnSafetyCenterDataChangedListener"));
        addMethodHook(new Swallow("refreshSafetySources"));
    }

    /** Void calls that would throw SecurityException: do nothing. */
    private static class Swallow extends MethodHook {
        private final String name;

        Swallow(String name) {
            this.name = name;
        }

        @Override
        protected String getMethodName() {
            return name;
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) {
            return null;
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}
