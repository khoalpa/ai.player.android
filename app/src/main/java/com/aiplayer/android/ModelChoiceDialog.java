package com.aiplayer.android;

import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

final class ModelChoiceDialog {
    private ModelChoiceDialog() {}

    static void show(MainActivity activity, AppSettings settings, LinearLayout content, EditText search,
                     String title, List<String> keys, Function<String, String> label, Consumer<String> select) {
        List<ModelCatalogSearch.Choice> choices = new ArrayList<>();
        for (String key : keys) choices.add(new ModelCatalogSearch.Choice(key, label.apply(key)));
        ListView results = new ListView(activity);
        content.addView(results, new LinearLayout.LayoutParams(-1, activity.dp(280)));
        ArrayAdapter<ModelCatalogSearch.Choice> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1) {
            @Override @NonNull public View getView(int position, View recycled, @NonNull ViewGroup parent) {
                TextView row = (TextView) super.getView(position, recycled, parent);
                row.setTextColor(search.getCurrentTextColor());
                row.setTextSize(settings.textSize(14));
                return row;
            }
        };
        results.setAdapter(adapter);
        TextView empty = new TextView(activity);
        empty.setText(activity.ui("models.no_results"));
        empty.setTextColor(search.getCurrentTextColor());
        content.addView(empty);
        results.setEmptyView(empty);
        AlertDialog dialog = new PlayerAppearance.DialogBuilder(activity, settings).setTitle(title)
                .setView(content).setNegativeButton(activity.ui("common.cancel"), null).create();
        results.setOnItemClickListener((parent, row, position, id) -> {
            ModelCatalogSearch.Choice item = adapter.getItem(position);
            if (item == null) return;
            dialog.dismiss();
            select.accept(item.key);
        });
        adapter.addAll(choices);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                String query = ModelCatalogSearch.normalize(text.toString().trim());
                adapter.setNotifyOnChange(false);
                adapter.clear();
                for (ModelCatalogSearch.Choice item : choices) {
                    if (item.searchText.contains(query)) adapter.add(item);
                }
                adapter.notifyDataSetChanged();
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        activity.showSheet(dialog);
    }
}
