package top.niunaijun.blackbox.core.system.pm;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BVirtualPermissionStoreCapacityTest {

    @Test
    public void acceptsBatchThatEndsExactlyAtCapacity() {
        assertTrue(BVirtualPermissionStore.hasCapacityForNewGrants(99998, 2));
        assertTrue(BVirtualPermissionStore.hasCapacityForNewGrants(100000, 0));
    }

    @Test
    public void rejectsBatchThatWouldExceedCapacity() {
        assertFalse(BVirtualPermissionStore.hasCapacityForNewGrants(99999, 2));
        assertFalse(BVirtualPermissionStore.hasCapacityForNewGrants(100000, 1));
    }

    @Test
    public void rejectsInvalidCountsWithoutOverflow() {
        assertFalse(BVirtualPermissionStore.hasCapacityForNewGrants(-1, 0));
        assertFalse(BVirtualPermissionStore.hasCapacityForNewGrants(0, -1));
        assertFalse(BVirtualPermissionStore.hasCapacityForNewGrants(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }
}
