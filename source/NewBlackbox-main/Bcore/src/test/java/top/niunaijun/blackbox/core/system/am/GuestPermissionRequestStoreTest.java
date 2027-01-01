package top.niunaijun.blackbox.core.system.am;

import android.os.Binder;
import android.os.IBinder;

import org.junit.Test;

import static org.junit.Assert.*;

public class GuestPermissionRequestStoreTest {

    private static final String[] PERMISSIONS = {
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO"
    };

    @Test
    public void consumeIsOneShotAndPreservesRequestMetadata() {
        GuestPermissionRequestStore store = new GuestPermissionRequestStore();
        Object process = new Object();
        IBinder token = new Binder();

        String id = store.register(process, token, 7, "example.guest",
                "@android:requestPermissions:", 41, PERMISSIONS);

        assertNotNull(id);
        GuestPermissionRequestStore.PendingRequest request = store.consume(id, process, token);
        assertNotNull(request);
        assertEquals(7, request.userId);
        assertEquals("example.guest", request.packageName);
        assertEquals("@android:requestPermissions:", request.resultWho);
        assertEquals(41, request.requestCode);
        assertArrayEquals(PERMISSIONS, request.copyPermissionNames());
        assertNull(store.consume(id, process, token));
        assertEquals(0, store.size());
    }

    @Test
    public void mismatchedProcessOrActivityCannotConsumeRequest() {
        GuestPermissionRequestStore store = new GuestPermissionRequestStore();
        Object owner = new Object();
        IBinder token = new Binder();
        String id = store.register(owner, token, 0, "example.guest", null, 2, PERMISSIONS);

        assertNotNull(id);
        assertNull(store.consume(id, new Object(), token));
        assertNull(store.consume(id, owner, new Binder()));
        assertEquals(1, store.size());
        assertNotNull(store.consume(id, owner, token));
    }

    @Test
    public void cancellationIsScopedToExactActivityProcessAndUser() {
        GuestPermissionRequestStore store = new GuestPermissionRequestStore();
        Object processA = new Object();
        Object processB = new Object();
        IBinder tokenA = new Binder();
        IBinder tokenB = new Binder();

        assertNotNull(store.register(processA, tokenA, 1, "a.pkg", null, 1, PERMISSIONS));
        assertNotNull(store.register(processA, tokenB, 1, "a.pkg", null, 2, PERMISSIONS));
        assertNotNull(store.register(processB, tokenA, 2, "b.pkg", null, 3, PERMISSIONS));
        assertEquals(3, store.size());

        store.cancelActivity(1, tokenA);
        assertEquals(2, store.size());
        store.cancelProcess(processA);
        assertEquals(1, store.size());
        store.cancelUser(2);
        assertEquals(0, store.size());
    }

    @Test
    public void hostCompletionConsumesOpaqueRequestExactlyOnce() {
        GuestPermissionRequestStore store = new GuestPermissionRequestStore();
        Object owner = new Object();
        IBinder token = new Binder();
        String id = store.register(owner, token, 3, "guest.pkg", null, 9,
                new String[]{"android.permission.CAMERA"});

        assertNotNull(id);
        GuestPermissionRequestStore.PendingRequest completed = store.consumeForHost(id, 1);
        assertNotNull(completed);
        assertSame(owner, completed.ownerProcess);
        assertSame(token, completed.activityToken);
        assertNull(store.consumeForHost(id, 1));
        assertEquals(0, store.size());
    }

    @Test
    public void cancelRequestRemovesOnlyMatchingOpaqueId() {
        GuestPermissionRequestStore store = new GuestPermissionRequestStore();
        Object owner = new Object();
        IBinder token = new Binder();
        String first = store.register(owner, token, 0, "guest.one", null, 1,
                new String[]{"android.permission.CAMERA"});
        String second = store.register(owner, token, 0, "guest.two", null, 2,
                new String[]{"android.permission.RECORD_AUDIO"});

        assertNotNull(first);
        assertNotNull(second);
        assertEquals(2, store.size());
        assertFalse(store.cancelRequest("unknown-request-id"));
        assertTrue(store.cancelRequest(first));
        assertFalse(store.cancelRequest(first));
        assertEquals(1, store.size());
        GuestPermissionRequestStore.PendingRequest remaining = store.consumeForHost(second, 1);
        assertNotNull(remaining);
        assertEquals("guest.two", remaining.packageName);
        assertEquals(0, store.size());
    }

    @Test
    public void rejectsInvalidAndOversizedRequests() {
        GuestPermissionRequestStore store = new GuestPermissionRequestStore();
        Object process = new Object();
        IBinder token = new Binder();

        assertNull(store.register(null, token, 0, "a.pkg", null, 1, PERMISSIONS));
        assertNull(store.register(process, null, 0, "a.pkg", null, 1, PERMISSIONS));
        assertNull(store.register(process, token, -1, "a.pkg", null, 1, PERMISSIONS));
        assertNull(store.register(process, token, 0, " ", null, 1, PERMISSIONS));
        assertNull(store.register(process, token, 0, "a.pkg", null, 1, new String[0]));
        assertNull(store.register(process, token, 0, "a.pkg", null, 1,
                new String[GuestPermissionRequestStore.MAX_PERMISSIONS_PER_REQUEST + 1]));
        assertNull(store.register(process, token, 0, "a.pkg", null, 1,
                new String[]{"android.permission.CAMERA", null}));
        assertEquals(0, store.size());
    }

    @Test
    public void enforcesGlobalPendingRequestBound() {
        GuestPermissionRequestStore store = new GuestPermissionRequestStore();
        for (int i = 0; i < GuestPermissionRequestStore.MAX_PENDING_REQUESTS; i++) {
            assertNotNull(store.register(new Object(), new Binder(), i, "pkg." + i,
                    null, i, new String[]{"android.permission.CAMERA"}));
        }
        assertEquals(GuestPermissionRequestStore.MAX_PENDING_REQUESTS, store.size());
        assertNull(store.register(new Object(), new Binder(), 0, "overflow.pkg",
                null, 1, new String[]{"android.permission.CAMERA"}));
    }
}
