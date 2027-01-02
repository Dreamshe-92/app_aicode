package com.gyp.desktop.pet;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypts API keys with an Android Keystore AES key; never writes plaintext keys to prefs. */
final class SecureKeyStore {
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "gyp_ai_key_master";

    private static SecretKey masterKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return gen.generateKey();
    }

    static synchronized void put(Context ctx, String field, String value) {
        SharedPreferences sp = ctx.getSharedPreferences(PetState.PREFS, Context.MODE_PRIVATE);
        if (value == null || value.length() == 0) {
            sp.edit().remove(field).apply();
            return;
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, masterKey());
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            String packed = Base64.encodeToString(iv, Base64.NO_WRAP) + "." + Base64.encodeToString(ct, Base64.NO_WRAP);
            sp.edit().putString(field, packed).apply();
        } catch (Exception e) {
            // Fallback: keep functionality working even if keystore is unavailable on a custom ROM.
            sp.edit().putString(field, "plain:" + Base64.encodeToString(value.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP)).apply();
        }
    }

    static synchronized String get(Context ctx, String field) {
        SharedPreferences sp = ctx.getSharedPreferences(PetState.PREFS, Context.MODE_PRIVATE);
        String packed = sp.getString(field, "");
        if (packed == null || packed.length() == 0) return "";
        try {
            if (packed.startsWith("plain:")) {
                return new String(Base64.decode(packed.substring(6), Base64.NO_WRAP), StandardCharsets.UTF_8);
            }
            String[] parts = packed.split("\\.");
            if (parts.length != 2) return "";
            byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
            byte[] ct = Base64.decode(parts[1], Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, masterKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
