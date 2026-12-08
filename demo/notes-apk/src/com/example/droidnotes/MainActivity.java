package com.example.droidnotes;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    public static final String PREFS_NAME = "droidnotes_prefs";
    public static final String KEY_NOTES = "notes_blob";
    public static final String DELIM = "\n---NOTE_ITEM---\n";

    private final List<String> notes = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private HeaderBadgeView badgeView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("DroidNotes");
        setContentView(R.layout.activity_main);

        badgeView = findViewById(R.id.headerBadge);
        EditText input = findViewById(R.id.noteInput);
        Button addBtn = findViewById(R.id.addButton);
        ListView listView = findViewById(R.id.notesList);

        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, notes);
        listView.setAdapter(adapter);

        addBtn.setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if(text.isEmpty()) {
                Toast.makeText(this, "Enter a note first", Toast.LENGTH_SHORT).show();
                return;
            }
            notes.add(0, text);
            saveNotes(this, notes);
            input.setText("");
            refreshUi();
            Toast.makeText(this, "Note saved", Toast.LENGTH_SHORT).show();
        });

        listView.setOnItemClickListener((parent, view, position, id) -> {
            Intent intent = new Intent(this, DetailActivity.class);
            intent.putExtra("note_index", position);
            intent.putExtra("note_text", notes.get(position));
            startActivity(intent);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadNotes();
        refreshUi();
    }

    private void loadNotes() {
        notes.clear();
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String raw = prefs.getString(KEY_NOTES, null);
        if(raw == null) {
            notes.add("Welcome to DroidNotes! Click any note to open DetailActivity.");
            notes.add("Resize this window or switch Desktop/Tablet/Phone modes in View menu.");
            saveNotes(this, notes);
            return;
        }
        if(!raw.isEmpty()) {
            String[] parts = raw.split(DELIM, -1);
            for(String p : parts) {
                if(!p.isEmpty()) {
                    notes.add(p);
                }
            }
        }
    }

    private void refreshUi() {
        adapter.notifyDataSetChanged();
        if(badgeView != null) {
            badgeView.setNoteCount(notes.size());
        }
    }

    public static void saveNotes(Activity ctx, List<String> items) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String joined = String.join(DELIM, items);
        prefs.edit().putString(KEY_NOTES, joined).apply();
    }
}
