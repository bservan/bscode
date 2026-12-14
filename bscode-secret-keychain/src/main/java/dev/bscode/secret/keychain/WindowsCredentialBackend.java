package dev.bscode.secret.keychain;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import com.sun.jna.LastErrorException;
import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;

/** Windows: generic credentials in Credential Manager, target name {@code bscode/<key>}. */
final class WindowsCredentialBackend implements KeychainBackend {

    private static final int CRED_TYPE_GENERIC = 1;
    private static final int CRED_PERSIST_LOCAL_MACHINE = 2;
    private static final int ERROR_NOT_FOUND = 1168;

    /** CREDENTIALW from wincred.h. */
    @Structure.FieldOrder({ "Flags", "Type", "TargetName", "Comment", "LastWrittenLow", "LastWrittenHigh",
            "CredentialBlobSize", "CredentialBlob", "Persist", "AttributeCount", "Attributes", "TargetAlias",
            "UserName" })
    public static class Credential extends Structure {
        public int Flags;
        public int Type;
        public WString TargetName;
        public WString Comment;
        public int LastWrittenLow;
        public int LastWrittenHigh;
        public int CredentialBlobSize;
        public Pointer CredentialBlob;
        public int Persist;
        public int AttributeCount;
        public Pointer Attributes;
        public WString TargetAlias;
        public WString UserName;

        public Credential() {
        }

        public Credential(Pointer p) {
            super(p);
            read();
        }
    }

    interface Advapi32 extends Library {
        boolean CredWriteW(Credential credential, int flags) throws LastErrorException;

        boolean CredReadW(WString targetName, int type, int flags, PointerByReference credential)
                throws LastErrorException;

        boolean CredDeleteW(WString targetName, int type, int flags) throws LastErrorException;

        void CredFree(Pointer buffer);
    }

    private final Advapi32 advapi = Native.load("Advapi32", Advapi32.class);

    @Override
    public String name() {
        return "Windows Credential Manager";
    }

    @Override
    public Optional<String> get(String key) throws IOException {
        PointerByReference ref = new PointerByReference();
        try {
            advapi.CredReadW(target(key), CRED_TYPE_GENERIC, 0, ref);
        } catch (LastErrorException e) {
            if (e.getErrorCode() == ERROR_NOT_FOUND) {
                return Optional.empty();
            }
            throw new IOException("Credential Manager read failed (error " + e.getErrorCode() + ")", e);
        }
        try {
            Credential cred = new Credential(ref.getValue());
            byte[] bytes = cred.CredentialBlobSize == 0 ? new byte[0]
                    : cred.CredentialBlob.getByteArray(0, cred.CredentialBlobSize);
            return Optional.of(new String(bytes, StandardCharsets.UTF_8));
        } finally {
            advapi.CredFree(ref.getValue());
        }
    }

    @Override
    public void put(String key, String secret) throws IOException {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        Memory blob = new Memory(Math.max(1, bytes.length));
        blob.write(0, bytes, 0, bytes.length);
        Credential cred = new Credential();
        cred.Type = CRED_TYPE_GENERIC;
        cred.TargetName = target(key);
        cred.UserName = new WString(SERVICE);
        cred.CredentialBlobSize = bytes.length;
        cred.CredentialBlob = blob;
        cred.Persist = CRED_PERSIST_LOCAL_MACHINE;
        try {
            advapi.CredWriteW(cred, 0);
        } catch (LastErrorException e) {
            throw new IOException("Credential Manager write failed (error " + e.getErrorCode() + ")", e);
        } finally {
            blob.clear();
        }
    }

    @Override
    public void delete(String key) throws IOException {
        try {
            advapi.CredDeleteW(target(key), CRED_TYPE_GENERIC, 0);
        } catch (LastErrorException e) {
            if (e.getErrorCode() != ERROR_NOT_FOUND) {
                throw new IOException("Credential Manager delete failed (error " + e.getErrorCode() + ")", e);
            }
        }
    }

    private static WString target(String key) {
        return new WString(SERVICE + "/" + key);
    }
}
