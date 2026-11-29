package com.fuckets100.offline;

import android.content.Context;

/** 会话保活：token 失效（被官方客户端顶号）时用保存的密码重新登录。 */
final class CloudSession {

    private CloudSession() {}

    /** 返回可用 token；被顶号且没记住密码时抛出带说明的异常。 */
    static String ensureToken(Context c) throws Exception {
        String token = CloudAuth.token(c);
        if (token.isEmpty()) throw new Exception("还没有登录 e听说 账号");
        try {
            CloudApi.parentAccountId(token);
            return token;
        } catch (CloudApi.ApiException e) {
            if (!isExpired(e)) throw e;
            String fresh = relogin(c);
            if (fresh == null) {
                throw new Exception("登录已失效（可能被官方客户端顶号）。请回到云端首页重新登录，"
                        + "或勾选“记住密码”让 App 自动重登。");
            }
            return fresh;
        }
    }

    /** 用保存的手机号 + 密码重新登录；没有保存密码时返回 null。 */
    static String relogin(Context c) throws Exception {
        String phone = CloudAuth.phone(c);
        String password = CloudAuth.password(c);
        if (phone.isEmpty() || password.isEmpty()) return null;
        String token = CloudApi.login(phone, password, CloudAuth.deviceCode(c));
        String parentId = CloudApi.parentAccountId(token);
        if (parentId == null || parentId.isEmpty()) throw new Exception("账号下没有找到学生信息");
        CloudAuth.setToken(c, token);
        CloudAuth.setParentId(c, parentId);
        CloudApi.log("已用保存的密码自动重新登录");
        return token;
    }

    static boolean isExpired(CloudApi.ApiException e) {
        return e.code == 20004 || e.code == 401 || e.code == 40001;
    }
}
