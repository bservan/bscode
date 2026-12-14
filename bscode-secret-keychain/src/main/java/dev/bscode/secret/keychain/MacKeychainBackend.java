package dev.bscode.secret.keychain;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/** macOS: generic passwords in the user's login keychain, through Security.framework. */
final class MacKeychainBackend implements KeychainBackend {

    private static final int ERR_SEC_ITEM_NOT_FOUND = -25300;

    interface Security extends Library {
        int SecKeychainFindGenericPassword(Pointer keychainOrArray, int serviceNameLength, byte[] serviceName,
                int accountNameLength, byte[] accountName, IntByReference passwordLength,
                PointerByReference passwordData, PointerByReference itemRef);

        int SecKeychainAddGenericPassword(Pointer keychain, int serviceNameLength, byte[] serviceName,
                int accountNameLength, byte[] accountName, int passwordLength, byte[] passwordData,
                Pointer itemRef);

        int SecKeychainItemModifyContent(Pointer itemRef, Pointer attrList, int length, byte[] data);

        int SecKeychainItemDelete(Pointer itemRef);

        int SecKeychainItemFreeContent(Pointer attrList, Pointer data);
    }

    interface CoreFoundation extends Library {
        void CFRelease(Pointer cf);
    }

    private final Security security = Native.load("Security", Security.class);
    private final CoreFoundation coreFoundation = Native.load("CoreFoundation", CoreFoundation.class);
    private final byte[] service = SERVICE.getBytes(StandardCharsets.UTF_8);

    @Override
    public String name() {
        return "macOS Keychain";
    }

    @Override
    public synchronized Optional<String> get(String key) throws IOException {
        byte[] account = key.getBytes(StandardCharsets.UTF_8);
        IntByReference length = new IntByReference();
        PointerByReference data = new PointerByReference();
        int status = security.SecKeychainFindGenericPassword(null, service.length, service, account.length, account,
                length, data, null);
        if (status == ERR_SEC_ITEM_NOT_FOUND) {
            return Optional.empty();
        }
        check(status, "read");
        try {
            byte[] bytes = data.getValue().getByteArray(0, length.getValue());
            return Optional.of(new String(bytes, StandardCharsets.UTF_8));
        } finally {
            security.SecKeychainItemFreeContent(null, data.getValue());
        }
    }

    @Override
    public synchronized void put(String key, String secret) throws IOException {
        byte[] account = key.getBytes(StandardCharsets.UTF_8);
        byte[] password = secret.getBytes(StandardCharsets.UTF_8);
        PointerByReference item = new PointerByReference();
        int status = security.SecKeychainFindGenericPassword(null, service.length, service, account.length, account,
                null, null, item);
        if (status == ERR_SEC_ITEM_NOT_FOUND) {
            check(security.SecKeychainAddGenericPassword(null, service.length, service, account.length, account,
                    password.length, password, null), "add");
            return;
        }
        check(status, "find");
        try {
            check(security.SecKeychainItemModifyContent(item.getValue(), null, password.length, password), "update");
        } finally {
            coreFoundation.CFRelease(item.getValue());
        }
    }

    @Override
    public synchronized void delete(String key) throws IOException {
        byte[] account = key.getBytes(StandardCharsets.UTF_8);
        PointerByReference item = new PointerByReference();
        int status = security.SecKeychainFindGenericPassword(null, service.length, service, account.length, account,
                null, null, item);
        if (status == ERR_SEC_ITEM_NOT_FOUND) {
            return;
        }
        check(status, "find");
        try {
            check(security.SecKeychainItemDelete(item.getValue()), "delete");
        } finally {
            coreFoundation.CFRelease(item.getValue());
        }
    }

    private static void check(int status, String action) throws IOException {
        if (status != 0) {
            throw new IOException("Keychain " + action + " failed (OSStatus " + status + ")");
        }
    }
}
