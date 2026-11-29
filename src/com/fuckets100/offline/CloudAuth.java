package com.fuckets100.offline;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * 云端模式的本机状态：机器码（首次生成后固定）、token、父账户 ID。
 * 登录密码不落盘，token 过期时用 /user/rebind-code 换新 token，换不到再让用户重新登录。
 */
public final class CloudAuth {

    private static final String PREFS = "ets100_auth";

    private CloudAuth() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** ETS100 的设备码：dataMd5|macMd5，首次随机生成后保持不变，避免反复触发设备绑定。 */
    public static String deviceCode(Context c) {
        SharedPreferences sp = prefs(c);
        String code = sp.getString("device_code", null);
        if (code != null && code.contains("|") && code.length() > 20) return code;
        code = randomHex(16) + "|" + randomHex(16);
        sp.edit().putString("device_code", code).apply();
        return code;
    }

    public static String phone(Context c) {
        return prefs(c).getString("phone", "");
    }

    public static void setPhone(Context c, String phone) {
        prefs(c).edit().putString("phone", phone).apply();
    }

    public static String token(Context c) {
        return prefs(c).getString("token", "");
    }

    public static void setToken(Context c, String token) {
        prefs(c).edit().putString("token", token).apply();
    }

    public static String parentId(Context c) {
        return prefs(c).getString("parent_id", "");
    }

    public static void setParentId(Context c, String id) {
        prefs(c).edit().putString("parent_id", id).apply();
    }

    public static boolean loggedIn(Context c) {
        return !token(c).isEmpty() && !parentId(c).isEmpty();
    }

    /** 退出时保留机器码，避免下次登录又触发绑定校验。 */
    public static void logout(Context c) {
        prefs(c).edit().remove("phone").remove("token").remove("parent_id").remove("password").apply();
        Secret.wipe();
    }

    /** 记住密码（AES-GCM 加密后存 SharedPreferences）。 */
    public static void savePassword(Context c, String password) {
        String enc = Secret.encrypt(password);
        prefs(c).edit().putString("password", enc).apply();
    }

    public static String password(Context c) {
        String enc = prefs(c).getString("password", null);
        if (enc == null) return "";
        String plain = Secret.decrypt(enc);
        return plain == null ? "" : plain;
    }

    public static void clearPassword(Context c) {
        prefs(c).edit().remove("password").apply();
    }

    public static boolean hasPassword(Context c) {
        return !password(c).isEmpty();
    }

    private static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte v : b) sb.append(String.format(Locale.US, "%02X", v));
        return sb.toString();
    }

    static String md5Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02X", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
