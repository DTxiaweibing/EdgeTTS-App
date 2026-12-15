package io.github.myapp.r2;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 把对象存储的连接参数保存在本机，下次打开不用重填。
 *
 * <p>存在私有 SharedPreferences 里，应用沙箱内其他应用读不到。
 */
public final class R2CredentialStore {

    private static final String PREFS_NAME = "r2_credentials";
    private static final String KEY_ENDPOINT = "endpoint";
    private static final String KEY_ACCESS_KEY = "access_key";
    private static final String KEY_SECRET_KEY = "secret_key";

    private final SharedPreferences preferences;

    public R2CredentialStore(Context context) {
        this.preferences = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 保存连接参数。 */
    public void save(R2Credentials credentials) {
        preferences.edit()
                .putString(KEY_ENDPOINT, credentials.getEndpoint())
                .putString(KEY_ACCESS_KEY, credentials.getAccessKey())
                .putString(KEY_SECRET_KEY, credentials.getSecretKey())
                .apply();
    }

    /** 读取已保存的连接参数；没填全时返回 null。 */
    public R2Credentials load() {
        String endpoint = preferences.getString(KEY_ENDPOINT, "");
        String accessKey = preferences.getString(KEY_ACCESS_KEY, "");
        String secretKey = preferences.getString(KEY_SECRET_KEY, "");
        if (endpoint.isEmpty() || accessKey.isEmpty() || secretKey.isEmpty()) {
            return null;
        }
        return R2Credentials.of(endpoint, accessKey, secretKey);
    }

    /** 清空已保存的连接参数。 */
    public void clear() {
        preferences.edit().clear().apply();
    }
}
