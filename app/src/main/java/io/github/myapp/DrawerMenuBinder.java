package io.github.myapp;

import android.app.Dialog;
import android.view.View;

final class DrawerMenuBinder {

    private DrawerMenuBinder() {
    }

    static void bind(View panel, final Dialog dialog, final DrawerMenu.OnItemSelected listener) {
        bind(panel, dialog, R.id.tvDrawerSettings, new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onSettings();
            }
        });
        bind(panel, dialog, R.id.tvDrawerVoiceRoute, new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onVoiceRoute();
            }
        });
        bind(panel, dialog, R.id.tvDrawerStorage, new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onStorage();
            }
        });
        bind(panel, dialog, R.id.tvDrawerRadio, new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onRadioConfig();
            }
        });
    }

    private static void bind(View panel, final Dialog dialog, int id, final Runnable action) {
        View view = panel.findViewById(id);
        if (view == null) return;
        view.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                action.run();
            }
        });
    }
}
