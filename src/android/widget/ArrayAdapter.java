package android.widget;

import android.R;
import android.content.Context;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

public class ArrayAdapter<T> extends BaseAdapter {
    private final Context context;
    private final int resource;
    private final int fieldId;
    private final List<T> objects;

    public ArrayAdapter(Context context, int resource) {
        this(context, resource, 0, new ArrayList<>());
    }

    public ArrayAdapter(Context context, int resource, T[] objects) {
        this(context, resource, 0, new ArrayList<>(Arrays.asList(objects)));
    }

    public ArrayAdapter(Context context, int resource, List<T> objects) {
        this(context, resource, 0, objects != null ? objects : new ArrayList<>());
    }

    public ArrayAdapter(Context context, int resource, int textViewResourceId, List<T> objects) {
        this.context = context;
        this.resource = resource;
        this.fieldId = textViewResourceId;
        this.objects = objects != null ? objects : new ArrayList<>();
    }

    public void add(T object) {
        objects.add(object);
        notifyDataSetChanged();
    }

    public void addAll(Collection<? extends T> collection) {
        if(collection != null) {
            objects.addAll(collection);
            notifyDataSetChanged();
        }
    }

    public void insert(T object, int index) {
        objects.add(index, object);
        notifyDataSetChanged();
    }

    public void remove(T object) {
        objects.remove(object);
        notifyDataSetChanged();
    }

    public void clear() {
        objects.clear();
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return objects.size();
    }

    @Override
    public T getItem(int position) {
        return objects.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if(view == null) {
            if(resource == R.layout.simple_list_item_1 || resource == R.layout.simple_list_item_2) {
                TextView tv = new TextView(context);
                tv.setId(R.id.text1);
                tv.setPadding(14, 12, 14, 12);
                tv.setTextSize(15f);
                tv.setTextColor(Color.parseColor("#1E242B"));
                view = tv;
            } else {
                view = LayoutInflater.from(context).inflate(resource, parent, false);
            }
        }
        TextView text = fieldId != 0 ? view.findViewById(fieldId) : null;
        if(text == null && view instanceof TextView) {
            text = (TextView) view;
        } else if(text == null) {
            text = view.findViewById(R.id.text1);
        }
        if(text != null) {
            T item = getItem(position);
            text.setText(item != null ? item.toString() : "");
        }
        return view;
    }
}
