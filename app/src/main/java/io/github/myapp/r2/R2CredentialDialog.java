package io.github.myapp.r2;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 连接对象存储的凭据录入对话框：地址 / Access Key / Secret Key。
 *
 * <p>与原来的 R2App 一致：输入后先列一次桶测试连接，通过才保存并关闭。
 */
final class R2CredentialDialog {

    /** 连接成功回调，主线程执行。 */
    interface Listener {
        void onConnected(R2Credentials credentials);
    }

    private R2CredentialDialog() {
    }

    /**
     * 弹出凭据录入对话框。
     *
     * @param activity 宿主页面
     * @param preset   预填的凭据，可为 null
     * @param listener 连接成功回调
     */
    static void show(final Activity activity, R2Credentials preset, final Listener listener) {
        final LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        content.setPadding(pad, dp(activity, 6), pad, 0);

        final EditText etEndpoint = input(activity,
                "存储地址（账号级端点，不带 https://）",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText etAccess = input(activity, "Access Key", InputType.TYPE_CLASS_TEXT);
        final EditText etSecret = input(activity, "Secret Key",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (preset != null) {
            etEndpoint.setText(preset.getEndpoint());
            etAccess.setText(preset.getAccessKey());
            etSecret.setText(preset.getSecretKey());
        }
        content.addView(etEndpoint);
        content.addView(etAccess);
        content.addView(etSecret);

        final TextView status = new TextView(activity);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        status.setPadding(0, dp(activity, 8), 0, 0);
        status.setVisibility(View.GONE);
        content.addView(status);

        final AlertDialog alert = new AlertDialog.Builder(activity)
                .setTitle("连接对象存储")
                .setView(content)
                .setNegativeButton("取消", null)
                .setPositiveButton("连接", null)
                .create();
        alert.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface dialog) {
                alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View view) {
                                submit(activity, etEndpoint, etAccess, etSecret, status,
                                        alert, listener);
                            }
                        });
            }
        });
        alert.show();
        WindowManager.LayoutParams lp = alert.getWindow() == null ? null
                : alert.getWindow().getAttributes();
        if (lp != null) {
            lp.width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.9f);
            alert.getWindow().setAttributes(lp);
        }
    }

    /** 校验输入并在后台测试连接；通过后关闭对话框并回调。 */
    private static void submit(final Activity activity, EditText etEndpoint,
                               EditText etAccess, EditText etSecret, final TextView status,
                               final AlertDialog alert, final Listener listener) {
        final R2Credentials credentials;
        try {
            credentials = R2Credentials.of(etEndpoint.getText().toString(),
                    etAccess.getText().toString(), etSecret.getText().toString());
        } catch (R2Exception error) {
            status.setVisibility(View.VISIBLE);
            status.setText(error.getMessage());
            return;
        }
        status.setVisibility(View.VISIBLE);
        status.setText("正在测试连接…");
        alert.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        BackgroundExecutor.run(
                new BackgroundExecutor.Task<Void>() {
                    @Override
                    public Void run() {
                        new R2Client(credentials).listBuckets();
                        return null;
                    }
                },
                new BackgroundExecutor.SuccessCallback<Void>() {
                    @Override
                    public void onSuccess(Void ignored) {
                        alert.dismiss();
                        listener.onConnected(credentials);
                    }
                },
                new BackgroundExecutor.FailureCallback() {
                    @Override
                    public void onFailure(Exception error) {
                        status.setText(describe(error));
                        alert.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    }
                });
    }

    /** 一个带边框的输入框。 */
    private static EditText input(Activity activity, String hint, int inputType) {
        EditText et = new EditText(activity);
        et.setHint(hint);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setBackgroundResource(io.github.myapp.R.drawable.bg_meta_input);
        int h = dp(activity, 12);
        et.setPadding(h, dp(activity, 8), h, dp(activity, 8));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(activity, 10);
        et.setLayoutParams(params);
        return et;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static String describe(Exception error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "连接失败，请稍后重试";
        }
        return message;
    }
}
