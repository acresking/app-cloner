package top.niunaijun.blackbox.core;

import android.content.pm.PackageManager;

import java.util.HashSet;
import java.util.Set;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.entity.pm.InstallResult;


public class GmsCore {
    private static final String TAG = "GmsCore";

    private static final HashSet<String> GOOGLE_APP = new HashSet<>();
    private static final HashSet<String> GOOGLE_SERVICE = new HashSet<>();
    public static final String GMS_PKG = "com.google.android.gms";
    public static final String GSF_PKG = "com.google.android.gsf";
    public static final String VENDING_PKG = "com.android.vending";

    static {
        GOOGLE_APP.add(VENDING_PKG);
        GOOGLE_APP.add("com.google.android.play.games");
        GOOGLE_APP.add("com.google.android.wearable.app");
        GOOGLE_APP.add("com.google.android.wearable.app.cn");

        
        GOOGLE_SERVICE.add(GMS_PKG);
        GOOGLE_SERVICE.add(GSF_PKG);
        GOOGLE_SERVICE.add("com.google.android.gsf.login");
        GOOGLE_SERVICE.add("com.google.android.backuptransport");
        GOOGLE_SERVICE.add("com.google.android.backup");
        GOOGLE_SERVICE.add("com.google.android.configupdater");
        GOOGLE_SERVICE.add("com.google.android.syncadapters.contacts");
        GOOGLE_SERVICE.add("com.google.android.feedback");
        GOOGLE_SERVICE.add("com.google.android.onetimeinitializer");
        GOOGLE_SERVICE.add("com.google.android.partnersetup");
        GOOGLE_SERVICE.add("com.google.android.setupwizard");
        GOOGLE_SERVICE.add("com.google.android.syncadapters.calendar");
    }

    public static boolean isGoogleService(String packageName) {
        return GOOGLE_SERVICE.contains(packageName);
    }

    public static boolean isGoogleAppOrService(String str) {
        return GOOGLE_APP.contains(str) || GOOGLE_SERVICE.contains(str);
    }

    /**
     * The packages Google-dependent apps actually talk to. The remaining Google system apps
     * (setup wizard, partner setup, config updater, backup...) expect to run as privileged system
     * apps and are the usual source of "Google keeps stopping" crashes in a virtual environment.
     */
    private static final HashSet<String> MINIMAL = new HashSet<>();

    static {
        MINIMAL.add(GSF_PKG);
        MINIMAL.add("com.google.android.gsf.login");
        MINIMAL.add(GMS_PKG);
        MINIMAL.add(VENDING_PKG);
    }

    private static InstallResult installPackages(Set<String> list, int userId) {
        BlackBoxCore blackBoxCore = BlackBoxCore.get();
        // GSF first, then GMS, then the Play Store: later ones depend on the earlier ones.
        java.util.ArrayList<String> ordered = new java.util.ArrayList<>(list);
        java.util.Collections.sort(ordered, (a, b) -> Integer.compare(rank(a), rank(b)));
        for (String packageName : ordered) {
            if (blackBoxCore.isInstalled(packageName, userId)) {
                continue;
            }
            // Fast path: already registered by another clone -> only add this user.
            // (Not used for Google packages: sharing the registered copy made the Play Store crash on
            // some devices, so they are installed the original, fully isolated way.)
            try {
                BlackBoxCore.getContext().getPackageManager().getApplicationInfo(packageName, 0);
            } catch (PackageManager.NameNotFoundException e) {
                
                continue;
            }
            InstallResult installResult = blackBoxCore.installPackageAsUser(packageName, userId);
            if (!installResult.success) {
                return installResult;
            }
        }
        return new InstallResult();
    }

    private static int rank(String pkg) {
        if (GSF_PKG.equals(pkg)) return 0;
        if ("com.google.android.gsf.login".equals(pkg)) return 1;
        if (GMS_PKG.equals(pkg)) return 2;
        if (VENDING_PKG.equals(pkg)) return 3;
        return 4;
    }

    private static void uninstallPackages(Set<String> list, int userId) {
        BlackBoxCore blackBoxCore = BlackBoxCore.get();
        for (String packageName : list) {
            blackBoxCore.uninstallPackageAsUser(packageName, userId);
        }
    }

    /** Installs only the packages apps really need (see {@link #MINIMAL}). */
    public static InstallResult installGAppsMinimal(int userId) {
        InstallResult installResult = installPackages(MINIMAL, userId);
        if (!installResult.success) {
            uninstallGApps(userId);
        }
        return installResult;
    }

    /**
     * Google services without a virtual Play Store: GSF + login + GMS only. The Play Store (and with
     * it Play licensing / Play Integrity checks) is then answered by the phone's real one.
     */
    public static InstallResult installGAppsNoStore(int userId) {
        Set<String> set = new HashSet<>(MINIMAL);
        set.remove(VENDING_PKG);
        InstallResult installResult = installPackages(set, userId);
        if (!installResult.success) {
            uninstallGApps(userId);
        }
        return installResult;
    }

    public static InstallResult installGApps(int userId) {
        Set<String> googleApps = new HashSet<>();

        googleApps.addAll(GOOGLE_SERVICE);
        googleApps.addAll(GOOGLE_APP);

        InstallResult installResult = installPackages(googleApps, userId);
        if (!installResult.success) {
            uninstallGApps(userId);
            return installResult;
        }
        return installResult;
    }

    public static void uninstallGApps(int userId) {
        uninstallPackages(GOOGLE_SERVICE, userId);
        uninstallPackages(GOOGLE_APP, userId);
    }

    public static void remove(String packageName) {
        GOOGLE_SERVICE.remove(packageName);
        GOOGLE_APP.remove(packageName);
    }


    public static boolean isSupportGms() {
        try {
            BlackBoxCore.getPackageManager().getPackageInfo(GMS_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return false;
    }

    public static boolean isInstalledGoogleService(int userId) {
        return BlackBoxCore.get().isInstalled(GMS_PKG, userId);
    }
}