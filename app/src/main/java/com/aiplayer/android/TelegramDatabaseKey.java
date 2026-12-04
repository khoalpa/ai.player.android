package com.aiplayer.android;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import androidx.core.util.AtomicFile;
import android.util.Base64;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class TelegramDatabaseKey {
    private static final String ALIAS = "ai-player-telegram-db-wrap-v1";
    private static final int IV_BYTES = 12;
    private static final int KEY_BYTES = 32;

    private TelegramDatabaseKey() {}

    static synchronized String load(File directory) throws IOException, GeneralSecurityException {
        AtomicFile file = new AtomicFile(new File(directory, "db-key"));
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey wrappingKey = (SecretKey) store.getKey(ALIAS, null);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] key;
        byte[] existing = null;
        try {
            existing = file.readFully();
        } catch (FileNotFoundException missing) {
            if (file.getBaseFile().exists()) throw missing;
        }
        if (existing != null) {
            byte[] wrapped = existing;
            if (wrappingKey == null || wrapped.length != IV_BYTES + KEY_BYTES + 16) {
                throw new IOException("Telegram database key is unavailable");
            }
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey, new GCMParameterSpec(128, wrapped, 0, IV_BYTES));
            key = cipher.doFinal(wrapped, IV_BYTES, wrapped.length - IV_BYTES);
        } else {
            if (wrappingKey == null) {
                KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256).build());
                wrappingKey = generator.generateKey();
            }
            key = new byte[KEY_BYTES];
            new SecureRandom().nextBytes(key);
            try {
                cipher.init(Cipher.ENCRYPT_MODE, wrappingKey);
                byte[] iv = cipher.getIV();
                if (iv.length != IV_BYTES) throw new IOException("Unexpected Telegram key IV length");
                byte[] wrapped = cipher.doFinal(key);
                FileOutputStream output = file.startWrite();
                try {
                    output.write(iv);
                    output.write(wrapped);
                    output.getFD().sync();
                    file.finishWrite(output);
                } catch (IOException | RuntimeException error) {
                    file.failWrite(output);
                    throw error;
                }
                byte[] stored = file.readFully();
                if (stored.length != iv.length + wrapped.length
                        || !Arrays.equals(iv, Arrays.copyOfRange(stored, 0, iv.length))
                        || !Arrays.equals(wrapped, Arrays.copyOfRange(stored, iv.length, stored.length))) {
                    throw new IOException("Telegram key could not be stored");
                }
            } catch (IOException | GeneralSecurityException | RuntimeException error) {
                Arrays.fill(key, (byte) 0);
                throw error;
            }
        }
        try {
            return Base64.encodeToString(key, Base64.NO_WRAP);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }
}
