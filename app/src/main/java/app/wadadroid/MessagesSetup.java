// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.CheckBox;

/** One question about a messages widget: may everyone who sees the home screen read them? */
public class MessagesSetup extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        Intent result = new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        if (!WeatherSetup.isOurs(this, id, MessagesWidget.class)) { setResult(RESULT_CANCELED, result); finish(); return; }
        setResult(RESULT_OK, result);   // leaving with Back keeps the widget as it is
        setContentView(R.layout.messages_setup);
        CheckBox hide = findViewById(R.id.hide);
        hide.setChecked(MessagesWidget.hidesText(this, id));
        findViewById(R.id.cancel).setOnClickListener(v -> { setResult(RESULT_CANCELED, result); finish(); });
        findViewById(R.id.save).setOnClickListener(v -> {
            MessagesWidget.hideText(this, id, hide.isChecked());
            finish();
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isFinishing()) WidgetBase.drawAll(this, new MessagesWidget(), MeshStore.read(this));   // Android does not, after a setup screen
    }
}
