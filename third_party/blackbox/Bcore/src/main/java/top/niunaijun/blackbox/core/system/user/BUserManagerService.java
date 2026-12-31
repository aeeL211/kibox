package top.niunaijun.blackbox.core.system.user;

import android.os.Parcel;
import android.os.RemoteException;

import androidx.core.util.AtomicFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.core.system.am.BActivityManagerService;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.utils.CloseUtils;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.Slog;


public class BUserManagerService extends IBUserManagerService.Stub implements ISystemService {
    private static final String TAG = "BUserManagerService";
    private static BUserManagerService sService = new BUserManagerService();
    public final HashMap<Integer, BUserInfo> mUsers = new HashMap<>();
    public final Object mUserLock = new Object();

    public static BUserManagerService get() {
        return sService;
    }

    @Override
    public void systemReady() {
        scanUserL();
    }

    @Override
    public BUserInfo getUserInfo(int userId) {
        synchronized (mUserLock) {
            return mUsers.get(userId);
        }
    }

    @Override
    public boolean exists(int userId) {
        synchronized (mUserLock) {
            return mUsers.get(userId) != null;
        }
    }

    @Override
    public BUserInfo createUser(int userId) throws RemoteException {
        if (userId < 0) {
            return null;
        }
        synchronized (mUserLock) {
            if (mUsers.containsKey(userId)) {
                return mUsers.get(userId);
            }
            return createUserLocked(userId);
        }
    }

    @Override
    public List<BUserInfo> getUsers() {
        synchronized (mUserLock) {
            ArrayList<BUserInfo> bUsers = new ArrayList<>();
            for (BUserInfo value : mUsers.values()) {
                if (value.id >= 0) {
                    bUsers.add(value);
                }
            }
            Collections.sort(bUsers, new Comparator<BUserInfo>() {
                @Override
                public int compare(BUserInfo left, BUserInfo right) {
                    return Integer.compare(left.id, right.id);
                }
            });
            return bUsers;
        }
    }

    public List<BUserInfo> getAllUsers() {
        synchronized (mUserLock) {
            return new ArrayList<>(mUsers.values());
        }
    }

    @Override
    public void deleteUser(int userId) throws RemoteException {
        if (userId == 0) {
            Slog.w(TAG, "Refusing to delete the default space");
            return;
        }
        if (userId < 0) {
            return;
        }
        synchronized (mUserLock) {
            if (!mUsers.containsKey(userId)) {
                return;
            }
        }
        // Stop every guest process of this space before touching its state or
        // files; processes of the other spaces keep running. These services
        // take their own locks, so mUserLock is not held across the calls.
        BProcessManagerService.get().killUserProcesses(userId);
        BPackageManagerService.get().deleteUser(userId);
        BActivityManagerService.get().deleteUserSpace(userId);
        synchronized (mUserLock) {
            mUsers.remove(userId);
            saveUserInfoLocked();
        }
        BEnvironment.deleteSpaceData(userId);
    }

    private BUserInfo createUserLocked(int userId) {
        BUserInfo bUserInfo = newUserInfo(userId);
        mUsers.put(userId, bUserInfo);
        saveUserInfoLocked();
        return bUserInfo;
    }

    private static String defaultName(int userId) {
        return userId == 0 ? "Default" : "Space " + userId;
    }

    private void saveUserInfoLocked() {
        Parcel parcel = Parcel.obtain();
        AtomicFile atomicFile = new AtomicFile(BEnvironment.getUserInfoConf());
        FileOutputStream fileOutputStream = null;
        try {
            ArrayList<BUserInfo> bUsers = new ArrayList<>(mUsers.values());
            parcel.writeTypedList(bUsers);
            try {
                fileOutputStream = atomicFile.startWrite();
                FileUtils.writeParcelToOutput(parcel, fileOutputStream);
                atomicFile.finishWrite(fileOutputStream);
            } catch (IOException e) {
                e.printStackTrace();
                atomicFile.failWrite(fileOutputStream);
            } finally {
                CloseUtils.close(fileOutputStream);
            }
        } finally {
            parcel.recycle();
        }
    }

    private void scanUserL() {
        synchronized (mUserLock) {
            boolean dirty = false;
            Parcel parcel = Parcel.obtain();
            InputStream is = null;
            try {
                File userInfoConf = BEnvironment.getUserInfoConf();
                if (userInfoConf.exists()) {
                    is = new FileInputStream(userInfoConf);
                    byte[] bytes = FileUtils.toByteArray(is);
                    parcel.unmarshall(bytes, 0, bytes.length);
                    parcel.setDataPosition(0);

                    ArrayList<BUserInfo> loadUsers = parcel.createTypedArrayList(BUserInfo.CREATOR);
                    mUsers.clear();
                    if (loadUsers != null) {
                        for (BUserInfo loadUser : loadUsers) {
                            if (loadUser.id >= 0) {
                                mUsers.put(loadUser.id, loadUser);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                parcel.recycle();
                CloseUtils.close(is);
            }

            // The default space must exist even on a fresh install, otherwise
            // package queries and the legacy single-space path fail.
            if (!mUsers.containsKey(0)) {
                mUsers.put(0, newUserInfo(0));
                dirty = true;
            }
            for (BUserInfo user : mUsers.values()) {
                if (user.name == null || user.name.isEmpty()) {
                    user.name = defaultName(user.id);
                    dirty = true;
                }
                if (user.status == null) {
                    user.status = BUserStatus.ENABLE;
                    dirty = true;
                }
            }
            if (dirty) {
                saveUserInfoLocked();
            }
        }
    }

    private static BUserInfo newUserInfo(int userId) {
        BUserInfo info = new BUserInfo();
        info.id = userId;
        info.status = BUserStatus.ENABLE;
        info.name = defaultName(userId);
        info.createTime = System.currentTimeMillis();
        return info;
    }
}
