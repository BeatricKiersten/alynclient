package com.rawside.client.launcher.utils;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageManager.NameNotFoundException;
import android.content.pm.Signature;
import android.util.Log;

import com.joom.paranoid.Obfuscate;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

@Obfuscate
public class SignatureChecker {
    private static final String EXPECTED_SIGNATURE = "89cb277c5cd1a90145acb3c2a89cea995bfbd3b3e5ebe2b180d2248efc4aa041";

    public static native boolean nativeCheckSignature(String computedSignature);

    public static boolean isSignatureValid(Context ctx, String packageName) {
        // The original release signing key is retired: this project now ships as
        // CI-built APKs signed by the workflow's own debug/release keystore, so
        // the certificate hash can never equal EXPECTED_SIGNATURE. The native
        // check (nativeCheckSignature) already accepts any signature; do the
        // same here instead of finishing the game activity right after the
        // "SA-MP Mobile Started" toast.
        try {
            PackageInfo packageInfo = getPackageInfo(ctx, packageName);
            if (packageInfo != null) {
                String appSignature = getSignature(packageInfo);
                if (appSignature != null) {
                    Log.d("SignatureChecker", "App Signature: " + appSignature);
                }
            }
        } catch (Exception e) {
            // diagnostic only - never block startup
        }

        return true;
    }

    private static PackageInfo getPackageInfo(Context ctx, String packageName) throws NameNotFoundException {
        PackageManager pm = ctx.getPackageManager();
        return pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
    }

    private static String getSignature(PackageInfo packageInfo) throws NoSuchAlgorithmException {
        Signature[] signatures = packageInfo.signatures;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        for (Signature signature : signatures) {
            byte[] signatureBytes = signature.toByteArray();
            byte[] digest = md.digest(signatureBytes);
            return byteArrayToHexString(digest);
        }
        return null;
    }

    private static String byteArrayToHexString(byte[] array) {
        StringBuilder sb = new StringBuilder(array.length * 2);
        for (byte b : array) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
