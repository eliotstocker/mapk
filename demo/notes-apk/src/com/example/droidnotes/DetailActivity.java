package com.example.droidnotes;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

public class DetailActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Note Detail");
        setContentView(R.layout.activity_detail);

        int noteIndex = getIntent().getIntExtra("note_index", -1);
        String noteText = getIntent().getStringExtra("note_text");

        TextView body = findViewById(R.id.detailBody);
        body.setText(noteText != null ? noteText : "(empty)");

        Button deleteBtn = findViewById(R.id.deleteButton);
        deleteBtn.setOnClickListener(v -> {
            if(noteIndex >= 0) {
                SharedPreferences prefs = getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE);
                String raw = prefs.getString(MainActivity.KEY_NOTES, "");
                List<String> items = new ArrayList<>();
                if(!raw.isEmpty()) {
                    for(String p : raw.split(MainActivity.DELIM, -1)) {
                        if(!p.isEmpty()) {
                            items.add(p);
                        }
                    }
                }
                if(noteIndex < items.size()) {
                    items.remove(noteIndex);
                    MainActivity.saveNotes(this, items);
                    Toast.makeText(this, "Note deleted", Toast.LENGTH_SHORT).show();
                }
            }
            finish();
        });

        Button backBtn = findViewById(R.id.backButton);
        backBtn.setOnClickListener(v -> finish());
    }
}
