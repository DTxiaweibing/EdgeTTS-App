package io.github.myapp;

import android.app.Activity;
import android.content.Intent;
import android.widget.Toast;

final class ActivityLauncher {

    private ActivityLauncher() {
    }

    static void open(Activity activity, Class<?> targetClass) {
        if (activity == null || targetClass == null) return;
        try {
            activity.startActivity(new Intent(activity, targetClass));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(activity, "页面未找到", Toast.LENGTH_SHORT).show();
        }
    }
}
