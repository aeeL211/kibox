package top.niunaijun.blackbox.core.env;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.FileUtils;


public class BEnvironment {
    // The guest's Android/data sandbox is the launcher's external files dir, so
    // game files appear there without an extra Android/data subfolder.
    private static final File sVirtualRoot =
            new File(BlackBoxCore.getContext().getCacheDir().getParent(), "kibox");
    private static final File sExternalVirtualRoot = externalRoot();
    // Guest app data lives in the app's external Android/data tree so internal
    // app storage only keeps the executable code (base APKs, native libs) and
    // the small engine configuration. External storage is mounted noexec, so
    // code cannot be relocated here.
    private static final File sExternalDataRoot = externalDataRoot();

    private static File externalDataRoot() {
        File parent = sExternalVirtualRoot.getParentFile();
        return new File(parent != null ? parent : sExternalVirtualRoot, "kibox");
    }

    private static File externalRoot() {
        File external = BlackBoxCore.getContext().getExternalFilesDir(null);
        if (external != null)
            return external;
        // Keep the same layout invariant as the normal path:
        // getExternalUserDir(0) == getExternalSpaceDir(0)/files.
        return new File(new File(BlackBoxCore.getContext().getFilesDir(), "external"),
                "space0/files");
    }

    public static File EMPTY_JAR = new File(getCacheDir(), "empty.apk");

    public static void load() {
        FileUtils.mkdirs(sVirtualRoot);
        FileUtils.mkdirs(sExternalVirtualRoot);
        FileUtils.mkdirs(sExternalDataRoot);
        FileUtils.mkdirs(getSystemDir());
        FileUtils.mkdirs(getCacheDir());
        FileUtils.mkdirs(getProcDir());
        migrateLegacyUserData("data/user");
        migrateLegacyUserData("data/user_de");
    }

    /**
     * Moves guest data written by older versions from internal to external
     * storage. Missing files are copied first and the internal tree is deleted
     * only after every entry succeeded, so a migration failure never loses
     * data; existing external files are kept as the newer copy.
     */
    private static void migrateLegacyUserData(String relativePath) {
        File legacy = new File(sVirtualRoot, relativePath);
        if (!legacy.isDirectory()) {
            return;
        }
        File target = new File(sExternalDataRoot, relativePath);
        if (copyMissing(legacy, target) && deleteTree(legacy)) {
            return;
        }
        // Keep whatever could not be moved; the next boot retries.
    }

    private static boolean copyMissing(File source, File target) {
        if (source.isDirectory()) {
            if (!target.isDirectory() && !target.mkdirs()) {
                return false;
            }
            File[] children = source.listFiles();
            if (children == null) {
                return false;
            }
            for (File child : children) {
                if (!copyMissing(child, new File(target, child.getName()))) {
                    return false;
                }
            }
            return true;
        }
        if (!source.isFile()) {
            return true;
        }
        if (target.exists()) {
            // Existing external files win; a retry must never overwrite data
            // that a newer run already wrote there.
            return target.isFile();
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            return false;
        }
        // Copy next to the destination first so an interrupted migration
        // never leaves a partial target that looks complete.
        File temp = new File(parent, "." + target.getName() + ".kibox_migrate");
        //noinspection ResultOfMethodCallIgnored
        temp.delete();
        try {
            FileUtils.copyFile(source, temp);
            if (temp.length() != source.length()) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return false;
            }
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return target.isFile();
            }
            if (!temp.renameTo(target)) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return false;
            }
            return true;
        } catch (java.io.IOException e) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return false;
        }
    }

    private static boolean deleteTree(File file) {
        if (!file.exists()) {
            return true;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) {
                return false;
            }
            for (File child : children) {
                if (!deleteTree(child)) {
                    return false;
                }
            }
        }
        return file.delete();
    }

    public static File getVirtualRoot() {
        return sVirtualRoot;
    }

    public static File getExternalVirtualRoot() {
        return sExternalVirtualRoot;
    }

    public static File getSystemDir() {
        return new File(sVirtualRoot, "system");
    }

    public static File getProcDir() {
        return new File(sVirtualRoot, "proc");
    }

    public static File getCacheDir() {
        return new File(sVirtualRoot, "cache");
    }

    public static File getUserInfoConf() {
        return new File(getSystemDir(), "user.conf");
    }

    public static File getAccountsConf() {
        return new File(getSystemDir(), "accounts.conf");
    }

    public static File getUidConf() {
        return new File(getSystemDir(), "uid.conf");
    }

    public static File getSharedUserConf() {
        return new File(getSystemDir(), "shared-user.conf");
    }

    public static File getXPModuleConf() {
        return new File(getSystemDir(), "xposed-module.conf");
    }

    public static File getFakeLocationConf() {
        return new File(getSystemDir(), "fake-location.conf");
    }

    public static File getPackageConf(String packageName) {
        return new File(getAppDir(packageName), "package.conf");
    }

    /**
     * Root that holds the isolated files tree of every extra space. The
     * default space keeps living directly in getExternalUserDir(0) for
     * compatibility with existing clones.
     */
    public static File getExternalSpacesDir() {
        return new File(sExternalVirtualRoot, "spaces");
    }

    /**
     * Package sandbox root for a space: the guest's Android/data/package
     * equivalent. Default space 0 is the launcher package dir; extra spaces
     * live under the launcher's files/spaces/userId.
     */
    public static File getExternalSpaceDir(int userId) {
        if (userId == 0) {
            File parent = sExternalVirtualRoot.getParentFile();
            return parent != null ? parent : sExternalVirtualRoot;
        }
        return new File(getExternalSpacesDir(), String.valueOf(userId));
    }

    public static File getExternalUserDir(int userId) {
        // The guest's external files dir. Space 0 is the launcher files dir,
        // matching the single-space layout; every other space owns a subtree.
        if (userId == 0) {
            return sExternalVirtualRoot;
        }
        return new File(getExternalSpaceDir(userId), "files");
    }

    public static File getExternalDataRoot() {
        return sExternalDataRoot;
    }

    public static File getUserDir(int userId) {
        return new File(sExternalDataRoot, String.format(Locale.CHINA, "data/user/%d", userId));
    }

    public static File getExternalObbDir(String packageName, int userId) {
        return getExternalObbSpaceDir(userId);
    }

    public static File getExternalObbSpaceDir(int userId) {
        File obbDir = BlackBoxCore.getContext().getObbDir();
        if (obbDir == null) {
            // Must stay outside the default external space root so cleaning
            // space 0 cannot take the OBB data of every space with it.
            obbDir = new File(BlackBoxCore.getContext().getFilesDir(), "obb");
        }
        if (userId == 0) {
            return obbDir;
        }
        return new File(new File(obbDir, "spaces"), String.valueOf(userId));
    }


    public static File getDeDataDir(String packageName, int userId) {
        return new File(sExternalDataRoot, String.format(Locale.CHINA, "data/user_de/%d/%s", userId, packageName));
    }

    public static File getExternalDataDir(String packageName, int userId) {
        return getExternalSpaceDir(userId);
    }


    public static File getDataDir(String packageName, int userId) {
        return new File(sExternalDataRoot, String.format(Locale.CHINA, "data/user/%d/%s", userId, packageName));
    }

    public static File getProcDir(int pid) {
        File file = new File(getProcDir(), String.format(Locale.CHINA, "%d", pid));
        FileUtils.mkdirs(file);
        return file;
    }

    public static File getExternalDataFilesDir(String packageName, int userId) {
        return getExternalUserDir(userId);
    }

    public static File getDataFilesDir(String packageName, int userId) {
        return new File(getDataDir(packageName, userId), "files");
    }

    public static File getExternalDataCacheDir(String packageName, int userId) {
        if (userId == 0) {
            File cache = BlackBoxCore.getContext().getExternalCacheDir();
            if (cache != null) {
                return cache;
            }
        }
        return new File(getExternalDataDir(packageName, userId), "cache");
    }

    public static File getDataCacheDir(String packageName, int userId) {
        return new File(getDataDir(packageName, userId), "cache");
    }

    public static File getDataLibDir(String packageName, int userId) {
        return new File(getDataDir(packageName, userId), "lib");
    }

    public static File getDataDatabasesDir(String packageName, int userId) {
        return new File(getDataDir(packageName, userId), "databases");
    }

    public static File getAppRootDir() {
        return getAppDir("");
    }

    public static File getAppDir(String packageName) {
        return new File(sVirtualRoot, "data/app/" + packageName);
    }

    public static File getBaseApkDir(String packageName) {
        return new File(sVirtualRoot, "data/app/" + packageName + "/base.apk");
    }

    public static File getAppLibDir(String packageName) {
        return new File(getAppDir(packageName), "lib");
    }

    /**
     * Removes the external data of one package in one space. Space 0 shares
     * its root with the launcher logs and with the roots of extra spaces, so
     * only the guest-owned children and the external cache contents are
     * removed there; the cache directory itself stays in place.
     */
    public static void deleteExternalUserData(String packageName, int userId) {
        if (userId == 0) {
            // Keep launcher-owned files that live under the shared root.
            deleteChildrenExcept(
                    getExternalUserDir(0), "logs", "spaces", "packages", "components");
            // Keep "kibox", the external VM app data root; only the package's
            // own data dirs were removed before this call.
            deleteChildrenExcept(getExternalSpaceDir(0), "files", "cache", "kibox");
            deleteChildren(getExternalDataCacheDir(packageName, 0));
        }
        // Extra spaces share one external tree and OBB directory across every
        // package, so uninstalling one package (for example a component) must
        // keep the game data of the other packages in that space. The space's
        // tree is removed by deleteSpaceData when the space itself is deleted.
    }

    /**
     * Removes the private roots of an extra space. The default space is never
     * deleted here; it would take the launcher logs and all spaces with it.
     */
    public static void deleteSpaceData(int userId) {
        if (userId == 0) {
            return;
        }
        FileUtils.deleteDir(getUserDir(userId));
        FileUtils.deleteDir(new File(sExternalDataRoot, String.format(Locale.CHINA, "data/user_de/%d", userId)));
        FileUtils.deleteDir(getExternalSpaceDir(userId));
        FileUtils.deleteDir(getExternalObbSpaceDir(userId));
    }

    private static void deleteChildren(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            FileUtils.deleteDir(child);
        }
    }

    private static void deleteChildrenExcept(File dir, String... keepNames) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        Set<String> keep = new HashSet<>(Arrays.asList(keepNames));
        for (File child : children) {
            if (keep.contains(child.getName())) {
                continue;
            }
            FileUtils.deleteDir(child);
        }
    }

    public static File getXSharedPreferences(String packageName, String prefFileName) {
       return new File(BEnvironment.getDataDir(packageName, BlackBoxCore.getUserId()), "shared_prefs/" + prefFileName + ".xml");
    }
}
