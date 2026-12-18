package app.mayak.transfer;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Atomic encrypted snapshot. Never recreate the key over an existing store. */
final class MessageVault {
    private static final String PROVIDER = "AndroidKeyStore";
    private static final int MAGIC = 0x4d565432;
    private static final Object LOCK = new Object();
    private final String alias;
    private final AtomicFile file;

    MessageVault(Context context, String name) {
        alias = "mayak.v2." + name;
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), alias));
    }

    private SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance(PROVIDER);
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(alias, null);
        if (existing != null) return existing;
        if (!create) throw new IllegalStateException("Нет ключа хранилища");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER);
        generator.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }
    private static byte[] header(long rev) {
        return ByteBuffer.allocate(12).putInt(MAGIC).putLong(rev).array();
    }
    private static long revision(byte[] bytes) {
        ByteBuffer b=ByteBuffer.wrap(bytes);
        if (bytes.length<40 || b.getInt()!=MAGIC) throw new IllegalStateException("Ошибка формата хранилища");
        return b.getLong();
    }

    String read() throws Exception {
        synchronized (LOCK) {
            if (!file.getBaseFile().exists() && !new File(file.getBaseFile()+".bak").exists()) return "";
            byte[] data = file.readFully();
            long rev=revision(data);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,data,12,12));
            cipher.updateAAD(header(rev));
            byte[] plain=cipher.doFinal(data,24,data.length-24);
            return new String(plain,StandardCharsets.UTF_8);
        }
    }

    String write(String json, long expected) throws Exception {
        synchronized (LOCK) {
            byte[] bytes=json.getBytes(StandardCharsets.UTF_8);
            if (bytes.length>12*1024*1024 || bytes.length==0 || expected<0) return "size";
            boolean exists=file.getBaseFile().exists() || new File(file.getBaseFile()+".bak").exists();
            long current=exists ? revision(file.readFully()) : 0;
            if (current!=expected) return "stale";
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,key(!exists));
            byte[] iv=cipher.getIV(), header=header(current+1);
            if (iv.length!=12) throw new IllegalStateException("Неизвестный размер IV");
            cipher.updateAAD(header);
            byte[] sealed=cipher.doFinal(bytes);
            FileOutputStream out=file.startWrite();
            try {
                out.write(header);
                out.write(iv);
                out.write(sealed);
                file.finishWrite(out);
            } catch (Exception e) {
                file.failWrite(out);
                throw e;
            }
            return "ok";
        }
    }
    void delete() throws Exception {
        synchronized (LOCK) {
            file.delete();
            KeyStore store = KeyStore.getInstance(PROVIDER);
            store.load(null);
            store.deleteEntry(alias);
        }
    }
}
