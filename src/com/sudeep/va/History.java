package com.sudeep.va;
import android.app.AlertDialog;
import android.content.DialogInterface;
import java.util.List;

/** A simple, append-only log of what the app has read or answered, kept only in the on-phone database. */
class History {
    private final Main a;
    History(Main main) { a = main; }
    void add(String kind, String text) { a.db.addHistory(kind, text); }
    void show(final Tools tools) {
        final List<Db.Row> list = a.db.list("history", "kind", "text");
        if (list.isEmpty()) { android.widget.Toast.makeText(a, "History is empty", android.widget.Toast.LENGTH_LONG).show(); return; }
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            String t = list.get(i).b;
            labels[i] = list.get(i).a + ": " + (t.length() > 80 ? t.substring(0, 80) + "..." : t);
        }
        new AlertDialog.Builder(a).setTitle("Live history").setItems(labels, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int i) { tools.result(list.get(i).b); }
        }).setNeutralButton("Clear history", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int i) { a.db.clear("history"); }
        }).setNegativeButton("Close", null).show();
    }
}
