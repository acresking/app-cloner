package top.niunaijun.blackbox.core.system.am;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.pm.BPackage;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.core.system.pm.PackageMonitor;
import top.niunaijun.blackbox.entity.am.PendingResultData;
import top.niunaijun.blackbox.proxy.ProxyBroadcastReceiver;
import top.niunaijun.blackbox.utils.Slog;


public class BroadcastManager implements PackageMonitor {
    public static final String TAG = "BroadcastManager";

    public static final int TIMEOUT = 9000;

    public static final int MSG_TIME_OUT = 1;

    private static BroadcastManager sBroadcastManager;

    private final BActivityManagerService mAms;
    private final BPackageManagerService mPms;
    private final Map<String, List<BroadcastReceiver>> mReceivers = new HashMap<>();
    private final Map<String, PendingResultData> mReceiversData = new HashMap<>();

    private final Handler mHandler = new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(Message msg) {
            super.handleMessage(msg);
            switch (msg.what) {
                case MSG_TIME_OUT:
                    try {
                        PendingResultData data = (PendingResultData) msg.obj;
                        data.build().finish();
                        Slog.d(TAG, "Timeout Receiver: " + data);
                    } catch (Throwable ignore) {
                    }
                    break;
            }
        }
    };

    public static BroadcastManager startSystem(BActivityManagerService ams, BPackageManagerService pms) {
        if (sBroadcastManager == null) {
            synchronized (BroadcastManager.class) {
                if (sBroadcastManager == null) {
                    sBroadcastManager = new BroadcastManager(ams, pms);
                }
            }
        }
        return sBroadcastManager;
    }

    public BroadcastManager(BActivityManagerService ams, BPackageManagerService pms) {
        mAms = ams;
        mPms = pms;
    }

    public void startup() {
        mPms.addPackageMonitor(this);
        List<BPackageSettings> bPackageSettings = mPms.getBPackageSettings();
        for (BPackageSettings bPackageSetting : bPackageSettings) {
            BPackage bPackage = bPackageSetting.pkg;
            registerPackage(bPackage);
        }
    }

    /*
     * One real receiver per distinct intent filter, shared by every package that declares it.
     * ProxyBroadcastReceiver only forwards the broadcast to the engine, which then delivers it to
     * the right clones, so one registration per filter is enough. Before, every install (every new
     * clone) registered all of an app's filters again without removing the old ones, until Android's
     * limit of 1000 receivers per process was hit ("Too many receivers") and broadcasts were also
     * delivered many times over.
     */
    private final Map<String, BroadcastReceiver> mFilterReceivers = new HashMap<>();
    private final Map<String, java.util.Set<String>> mFilterUsers = new HashMap<>();
    private final Map<String, java.util.Set<String>> mPackageFilters = new HashMap<>();

    private static String filterKey(android.content.IntentFilter f) {
        StringBuilder sb = new StringBuilder();
        java.util.List<String> parts = new ArrayList<>();
        for (int i = 0; i < f.countActions(); i++) parts.add("a:" + f.getAction(i));
        for (int i = 0; i < f.countCategories(); i++) parts.add("c:" + f.getCategory(i));
        for (int i = 0; i < f.countDataSchemes(); i++) parts.add("s:" + f.getDataScheme(i));
        for (int i = 0; i < f.countDataTypes(); i++) parts.add("t:" + f.getDataType(i));
        for (int i = 0; i < f.countDataAuthorities(); i++) {
            android.content.IntentFilter.AuthorityEntry e = f.getDataAuthority(i);
            parts.add("h:" + e.getHost() + ":" + e.getPort());
        }
        for (int i = 0; i < f.countDataPaths(); i++) parts.add("p:" + f.getDataPath(i).toString());
        java.util.Collections.sort(parts);
        sb.append(f.getPriority());
        for (String part : parts) sb.append('|').append(part);
        return sb.toString();
    }

    private void registerPackage(BPackage bPackage) {
        synchronized (mReceivers) {
            String pkg = bPackage.packageName;
            java.util.Set<String> keys = mPackageFilters.get(pkg);
            if (keys == null) {
                keys = new java.util.HashSet<>();
                mPackageFilters.put(pkg, keys);
            }
            int added = 0;
            for (BPackage.Activity receiver : bPackage.receivers) {
                for (BPackage.ActivityIntentInfo intent : receiver.intents) {
                    if (intent.intentFilter == null) continue;
                    String key = filterKey(intent.intentFilter);
                    if (!keys.add(key)) continue;
                    java.util.Set<String> users = mFilterUsers.get(key);
                    if (users == null) {
                        users = new java.util.HashSet<>();
                        mFilterUsers.put(key, users);
                    }
                    users.add(pkg);
                    if (mFilterReceivers.containsKey(key)) continue;
                    ProxyBroadcastReceiver proxy = new ProxyBroadcastReceiver();
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            BlackBoxCore.getContext().registerReceiver(proxy, intent.intentFilter, Context.RECEIVER_EXPORTED);
                        } else {
                            BlackBoxCore.getContext().registerReceiver(proxy, intent.intentFilter);
                        }
                        mFilterReceivers.put(key, proxy);
                        added++;
                    } catch (Throwable t) {
                        Slog.w(TAG, "registerReceiver failed for " + pkg + ": " + t);
                    }
                }
            }
            Slog.d(TAG, "register: " + pkg + ", new receivers: " + added + ", total: " + mFilterReceivers.size());
        }
    }

    private void unregisterPackage(String pkg) {
        synchronized (mReceivers) {
            java.util.Set<String> keys = mPackageFilters.remove(pkg);
            if (keys == null) return;
            for (String key : keys) {
                java.util.Set<String> users = mFilterUsers.get(key);
                if (users != null) {
                    users.remove(pkg);
                    if (!users.isEmpty()) continue;
                    mFilterUsers.remove(key);
                }
                BroadcastReceiver r = mFilterReceivers.remove(key);
                if (r != null) {
                    try {
                        BlackBoxCore.getContext().unregisterReceiver(r);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    public void sendBroadcast(PendingResultData pendingResultData) {
        synchronized (mReceiversData) {
            
            mReceiversData.put(pendingResultData.mBToken, pendingResultData);
            Message obtain = Message.obtain(mHandler, MSG_TIME_OUT, pendingResultData);
            mHandler.sendMessageDelayed(obtain, TIMEOUT);
        }
    }

    public void finishBroadcast(PendingResultData data) {
        synchronized (mReceiversData) {
            
            mHandler.removeMessages(MSG_TIME_OUT, mReceiversData.get(data.mBToken));
        }
    }

    @Override
    public void onPackageUninstalled(String packageName, boolean removeApp, int userId) {
        if (removeApp) unregisterPackage(packageName);
    }

    @Override
    public void onPackageInstalled(String packageName, int userId) {
        synchronized (mReceivers) {
            // Re-register from scratch: the app may have been updated with other receivers.
            unregisterPackage(packageName);
            BPackageSettings bPackageSetting = mPms.getBPackageSetting(packageName);
            if (bPackageSetting != null) {
                registerPackage(bPackageSetting.pkg);
            }
        }
    }
}
