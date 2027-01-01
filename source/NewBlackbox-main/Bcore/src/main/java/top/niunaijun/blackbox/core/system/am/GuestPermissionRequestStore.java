package top.niunaijun.blackbox.core.system.am;

import android.os.IBinder;
import android.os.SystemClock;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * In-memory, one-shot registry for guest runtime-permission requests.
 *
 * Registration is deliberately package-private: callers must first be authenticated by
 * BActivityManagerService and the activity token/permissions must be validated there.
 */
final class GuestPermissionRequestStore {
    static final int MAX_PENDING_REQUESTS = 128;
    static final long REQUEST_TTL_MS = 60_000L;
    static final int MAX_PERMISSIONS_PER_REQUEST = 32;

    private static final int REQUEST_ID_BYTES = 24;
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Map<String, PendingRequest> pending = new LinkedHashMap<>();

    static final class PendingRequest {
        final String requestId;
        final Object ownerProcess;
        final IBinder activityToken;
        final int userId;
        final String packageName;
        final String resultWho;
        final int requestCode;
        final String[] permissionNames;
        final long expiresAtElapsedRealtime;

        PendingRequest(String requestId, Object ownerProcess, IBinder activityToken,
                       int userId, String packageName, String resultWho, int requestCode,
                       String[] permissionNames, long expiresAtElapsedRealtime) {
            this.requestId = requestId;
            this.ownerProcess = ownerProcess;
            this.activityToken = activityToken;
            this.userId = userId;
            this.packageName = packageName;
            this.resultWho = resultWho;
            this.requestCode = requestCode;
            this.permissionNames = permissionNames.clone();
            this.expiresAtElapsedRealtime = expiresAtElapsedRealtime;
        }

        String[] copyPermissionNames() {
            return permissionNames.clone();
        }
    }

    synchronized String register(Object ownerProcess, IBinder activityToken, int userId,
                                 String packageName, String resultWho, int requestCode,
                                 String[] permissionNames) {
        if (ownerProcess == null || activityToken == null || userId < 0
                || packageName == null || packageName.trim().isEmpty()
                || permissionNames == null || permissionNames.length == 0
                || permissionNames.length > MAX_PERMISSIONS_PER_REQUEST) {
            return null;
        }
        for (String permission : permissionNames) {
            if (permission == null || permission.trim().isEmpty()) {
                return null;
            }
        }

        purgeExpiredLocked(SystemClock.elapsedRealtime());
        if (pending.size() >= MAX_PENDING_REQUESTS) {
            return null;
        }

        String requestId;
        do {
            requestId = createRequestId();
        } while (pending.containsKey(requestId));

        long expiresAt = SystemClock.elapsedRealtime() + REQUEST_TTL_MS;
        pending.put(requestId, new PendingRequest(requestId, ownerProcess, activityToken,
                userId, packageName, resultWho, requestCode, permissionNames, expiresAt));
        return requestId;
    }

    /**
     * Atomically consumes a request only when both process and activity identities match.
     * A mismatched caller cannot consume another guest's request.
     */
    /** Host completion path: atomically consume by opaque ID after caller authorization. */
    synchronized boolean cancelRequest(String requestId) {
        if (requestId == null || requestId.isEmpty()) return false;
        purgeExpiredLocked(SystemClock.elapsedRealtime());
        return pending.remove(requestId) != null;
    }

    synchronized PendingRequest consumeForHost(String requestId, int expectedPermissionCount) {
        if (requestId == null || expectedPermissionCount <= 0
                || expectedPermissionCount > MAX_PERMISSIONS_PER_REQUEST) return null;
        purgeExpiredLocked(SystemClock.elapsedRealtime());
        PendingRequest request = pending.get(requestId);
        if (request == null || request.permissionNames.length != expectedPermissionCount) {
            return null;
        }
        pending.remove(requestId);
        return request;
    }

    synchronized PendingRequest consume(String requestId, Object expectedOwnerProcess,
                                        IBinder expectedActivityToken) {
        if (requestId == null || expectedOwnerProcess == null || expectedActivityToken == null) {
            return null;
        }
        purgeExpiredLocked(SystemClock.elapsedRealtime());
        PendingRequest request = pending.get(requestId);
        if (request == null || request.ownerProcess != expectedOwnerProcess
                || request.activityToken != expectedActivityToken) {
            return null;
        }
        pending.remove(requestId);
        return request;
    }

    synchronized void cancelActivity(int userId, IBinder activityToken) {
        if (activityToken == null) return;
        removeMatchingLocked(request -> request.userId == userId
                && request.activityToken == activityToken);
    }

    synchronized void cancelProcess(Object processIdentity) {
        if (processIdentity == null) return;
        removeMatchingLocked(request -> request.ownerProcess == processIdentity);
    }

    synchronized void cancelUser(int userId) {
        removeMatchingLocked(request -> request.userId == userId);
    }

    synchronized int size() {
        purgeExpiredLocked(SystemClock.elapsedRealtime());
        return pending.size();
    }

    private void purgeExpiredLocked(long now) {
        Iterator<PendingRequest> iterator = pending.values().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().expiresAtElapsedRealtime <= now) {
                iterator.remove();
            }
        }
    }

    private void removeMatchingLocked(Matcher matcher) {
        Iterator<PendingRequest> iterator = pending.values().iterator();
        while (iterator.hasNext()) {
            if (matcher.matches(iterator.next())) {
                iterator.remove();
            }
        }
    }

    private static String createRequestId() {
        byte[] bytes = new byte[REQUEST_ID_BYTES];
        RANDOM.nextBytes(bytes);
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xff;
            chars[i * 2] = HEX[value >>> 4];
            chars[i * 2 + 1] = HEX[value & 0x0f];
        }
        Arrays.fill(bytes, (byte) 0);
        return new String(chars);
    }

    private interface Matcher {
        boolean matches(PendingRequest request);
    }
}
