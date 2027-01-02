// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.CheckBox;

/** Which messages a widget shows, and whether everyone who sees the home screen may read them. */
public class MessagesSetup extends Activity {
    private WidgetOptions options;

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
        options = new WidgetOptions(this, findViewById(R.id.options), new MessagesWidget(), id, state);
        findViewById(R.id.cancel).setOnClickListener(v -> { setResult(RESULT_CANCELED, result); finish(); });
        findViewById(R.id.save).setOnClickListener(v -> {
            MessagesWidget.hideText(this, id, hide.isChecked());
            options.save();
            finish();
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (options != null) options.keep(state);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isFinishing()) MeshStore.get(this).draw(new MessagesWidget());   // Android does not, after a setup screen
    }
}
