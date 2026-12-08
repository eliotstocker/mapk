package com.example.fragmentsdemo;

import android.app.Activity;
import android.app.ListFragment;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.ListView;

public class PlatformListFragment extends ListFragment {
    private static final String[] ITEMS = {
        "UPnP Renderer A",
        "Media Server B",
        "Living Room TV",
        "Kitchen Speaker"
    };

    @Override
    public void onActivityCreated(Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        if(getView() != null) {
            getView().setBackgroundColor(0xFFFFFFFF);
        }
        setListAdapter(new ArrayAdapter<>(getActivity(), android.R.layout.simple_list_item_1, ITEMS));
        log("PlatList.onActivityCreated (" + ITEMS.length + " items)");
    }

    @Override
    public void onStart() {
        super.onStart();
        log("PlatList.onStart");
    }

    @Override
    public void onResume() {
        super.onResume();
        log("PlatList.onResume");
    }

    @Override
    public void onListItemClick(ListView l, View v, int position, long id) {
        if(position >= 0 && position < ITEMS.length) {
            log("PlatList selected: " + ITEMS[position]);
        }
    }

    private void log(String msg) {
        Activity act = getActivity();
        if(act instanceof LifecycleHost) {
            ((LifecycleHost) act).logEvent(msg);
        }
    }
}
