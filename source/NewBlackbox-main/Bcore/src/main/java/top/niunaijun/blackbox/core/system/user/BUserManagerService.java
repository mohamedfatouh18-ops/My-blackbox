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
import java.util.HashMap;
import java.util.List;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.utils.CloseUtils;
import top.niunaijun.blackbox.utils.FileUtils;


public class BUserManagerService extends IBUserManagerService.Stub implements ISystemService {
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
        synchronized (mUsers) {
            return mUsers.get(userId) != null;
        }
    }

    @Override
    public BUserInfo createUser(int userId) throws RemoteException {
        synchronized (mUserLock) {
            if (exists(userId)) {
                return getUserInfo(userId);
            }
            return createUserLocked(userId);
        }
    }

    @Override
    public List<BUserInfo> getUsers() {
        synchronized (mUsers) {
            ArrayList<BUserInfo> bUsers = new ArrayList<>();
            for (BUserInfo value : mUsers.values()) {
                if (value.id >= 0) {
                    bUsers.add(value);
                }
            }
            return bUsers;
        }
    }

    public List<BUserInfo> getAllUsers() {
        synchronized (mUsers) {
            return new ArrayList<>(mUsers.values());
        }
    }

    @Override
    public void deleteUser(int userId) throws RemoteException {
        synchronized (mUserLock) {
            synchronized (mUsers) {
                top.niunaijun.blackbox.core.system.am.BActivityManagerService.get()
                        .cancelGuestPermissionRequestsForUser(userId);
                // Remove guest installations first. Each successful package removal
                // clears that package's grants; clearing the whole user store last
                // prevents those per-package cleanups from recreating an empty store.
                if (!BPackageManagerService.get().deleteUserSafely(userId)) {
                    throw new RemoteException("Unable to remove all virtual packages for user");
                }
                if (!top.niunaijun.blackbox.core.system.pm.BVirtualPermissionStore
                        .forUser(userId).clearUser()) {
                    // Keep the user record so deletion can be retried. Package cleanup
                    // is idempotent for packages already removed.
                    throw new RemoteException("Unable to securely delete virtual permission state");
                }

                // Remove user data before committing the user-list change. If any
                // directory remains, keep the user record so cleanup can be retried.
                File userDir = BEnvironment.getUserDir(userId);
                File externalUserDir = BEnvironment.getExternalUserDir(userId);
                FileUtils.deleteDir(userDir);
                FileUtils.deleteDir(externalUserDir);
                if (userDir.exists() || externalUserDir.exists()) {
                    throw new RemoteException("Unable to remove all virtual user data directories");
                }

                // Persist the new user list before changing in-memory state. A failed
                // AtomicFile write must not make the user disappear only in memory.
                ArrayList<BUserInfo> remainingUsers = new ArrayList<>();
                for (BUserInfo user : mUsers.values()) {
                    if (user.id != userId) {
                        remainingUsers.add(user);
                    }
                }
                if (!writeUserInfoLocked(remainingUsers)) {
                    throw new RemoteException("Unable to persist virtual user removal");
                }
                mUsers.remove(userId);
            }
        }
    }

    private BUserInfo createUserLocked(int userId) throws RemoteException {
        BUserInfo bUserInfo = new BUserInfo();
        bUserInfo.id = userId;
        bUserInfo.status = BUserStatus.ENABLE;
        mUsers.put(userId, bUserInfo);
        synchronized (mUsers) {
            if (!writeUserInfoLocked(new ArrayList<>(mUsers.values()))) {
                mUsers.remove(userId);
                throw new RemoteException("Unable to persist virtual user creation");
            }
        }
        return bUserInfo;
    }

    /**
     * Atomically persists the supplied user snapshot. The caller updates the
     * in-memory map only after this method reports a successful commit.
     */
    private boolean writeUserInfoLocked(List<BUserInfo> users) {
        Parcel parcel = Parcel.obtain();
        AtomicFile atomicFile = new AtomicFile(BEnvironment.getUserInfoConf());
        FileOutputStream fileOutputStream = null;
        boolean success = false;
        try {
            parcel.writeTypedList(new ArrayList<>(users));
            fileOutputStream = atomicFile.startWrite();
            FileUtils.writeParcelToOutput(parcel, fileOutputStream);
            atomicFile.finishWrite(fileOutputStream);
            fileOutputStream = null;
            success = true;
        } catch (IOException e) {
            e.printStackTrace();
            if (fileOutputStream != null) {
                atomicFile.failWrite(fileOutputStream);
                fileOutputStream = null;
            }
        } finally {
            CloseUtils.close(fileOutputStream);
            parcel.recycle();
        }
        return success;
    }

    private void scanUserL() {
        synchronized (mUserLock) {
            Parcel parcel = Parcel.obtain();
            InputStream is = null;
            try {
                File userInfoConf = BEnvironment.getUserInfoConf();
                if (!userInfoConf.exists()) {
                    return;
                }
                is = new FileInputStream(BEnvironment.getUserInfoConf());
                byte[] bytes = FileUtils.toByteArray(is);
                parcel.unmarshall(bytes, 0, bytes.length);
                parcel.setDataPosition(0);

                ArrayList<BUserInfo> loadUsers = parcel.createTypedArrayList(BUserInfo.CREATOR);
                if (loadUsers == null)
                    return;
                synchronized (mUsers) {
                    mUsers.clear();
                    for (BUserInfo loadUser : loadUsers) {
                        mUsers.put(loadUser.id, loadUser);
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                parcel.recycle();
                CloseUtils.close(is);
            }
        }
    }
}