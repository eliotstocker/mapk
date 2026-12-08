package android.preference;

import android.app.Fragment;
import android.app.FragmentTransaction;
import android.app.ListActivity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.util.Xml;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.xmlpull.v1.XmlPullParser;

public abstract class PreferenceActivity extends ListActivity
        implements PreferenceFragment.OnPreferenceStartFragmentCallback {
    public static final String EXTRA_SHOW_FRAGMENT = ":android:show_fragment";
    public static final String EXTRA_SHOW_FRAGMENT_ARGUMENTS = ":android:show_fragment_arguments";
    public static final String EXTRA_SHOW_FRAGMENT_TITLE = ":android:show_fragment_title";
    public static final String EXTRA_SHOW_FRAGMENT_SHORT_TITLE = ":android:show_fragment_short_title";
    public static final String EXTRA_NO_HEADERS = ":android:no_headers";
    public static final long HEADER_ID_UNDEFINED = -1L;

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final int FRAGMENT_CONTAINER_ID = 0x7f0e9901;

    private final ArrayList<Header> mHeaders = new ArrayList<>();
    private PreferenceManager mPreferenceManager;
    private FrameLayout mFragmentContainer;
    private HeaderAdapter mHeaderAdapter;

    public static final class Header implements Parcelable {
        public long id = HEADER_ID_UNDEFINED;
        public int titleRes;
        public CharSequence title;
        public int summaryRes;
        public CharSequence summary;
        public int breadCrumbTitleRes;
        public CharSequence breadCrumbTitle;
        public int breadCrumbShortTitleRes;
        public CharSequence breadCrumbShortTitle;
        public int iconRes;
        public String fragment;
        public Bundle fragmentArguments;
        public Intent intent;
        public Bundle extras;

        public Header() {
        }

        Header(Parcel in) {
            readFromParcel(in);
        }

        public CharSequence getTitle(Resources res) {
            if(titleRes != 0 && res != null) {
                return res.getText(titleRes);
            }
            return title;
        }

        public CharSequence getSummary(Resources res) {
            if(summaryRes != 0 && res != null) {
                return res.getText(summaryRes);
            }
            return summary;
        }

        public CharSequence getBreadCrumbTitle(Resources res) {
            if(breadCrumbTitleRes != 0 && res != null) {
                return res.getText(breadCrumbTitleRes);
            }
            return breadCrumbTitle;
        }

        public CharSequence getBreadCrumbShortTitle(Resources res) {
            if(breadCrumbShortTitleRes != 0 && res != null) {
                return res.getText(breadCrumbShortTitleRes);
            }
            return breadCrumbShortTitle;
        }

        @Override
        public int describeContents() {
            return 0;
        }

        @Override
        public void writeToParcel(Parcel dest, int flags) {
            dest.writeLong(id);
            dest.writeInt(titleRes);
            TextUtils.writeToParcel(title, dest, flags);
            dest.writeInt(summaryRes);
            TextUtils.writeToParcel(summary, dest, flags);
            dest.writeInt(breadCrumbTitleRes);
            TextUtils.writeToParcel(breadCrumbTitle, dest, flags);
            dest.writeInt(breadCrumbShortTitleRes);
            TextUtils.writeToParcel(breadCrumbShortTitle, dest, flags);
            dest.writeInt(iconRes);
            dest.writeString(fragment);
            dest.writeBundle(fragmentArguments);
            if(intent != null) {
                dest.writeInt(1);
                intent.writeToParcel(dest, flags);
            } else {
                dest.writeInt(0);
            }
            dest.writeBundle(extras);
        }

        public void readFromParcel(Parcel in) {
            id = in.readLong();
            titleRes = in.readInt();
            title = TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            summaryRes = in.readInt();
            summary = TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            breadCrumbTitleRes = in.readInt();
            breadCrumbTitle = TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            breadCrumbShortTitleRes = in.readInt();
            breadCrumbShortTitle = TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            iconRes = in.readInt();
            fragment = in.readString();
            fragmentArguments = in.readBundle();
            if(in.readInt() != 0) {
                intent = Intent.CREATOR.createFromParcel(in);
            } else {
                intent = null;
            }
            extras = in.readBundle();
        }

        public static final Creator<Header> CREATOR = new Creator<>() {
            @Override
            public Header createFromParcel(Parcel source) {
                return new Header(source);
            }

            @Override
            public Header[] newArray(int size) {
                return new Header[size];
            }
        };
    }

    private static final class HeaderAdapter extends BaseAdapter {
        private final Context context;
        private final List<Header> headers;
        private final int textPrimary;
        private final int textSecondary;

        HeaderAdapter(Context context, List<Header> headers) {
            this.context = context;
            this.headers = headers;
            this.textPrimary = resolveThemeColor(context, android.R.attr.textColorPrimary, 0xFF1F1F1F);
            this.textSecondary = resolveThemeColor(context, android.R.attr.textColorSecondary, 0xFF666666);
        }

        @Override
        public int getCount() {
            return headers.size();
        }

        @Override
        public Header getItem(int position) {
            return headers.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Header h = getItem(position);
            Resources res = context.getResources();
            float density = res.getDisplayMetrics().density;
            int padH = Math.round(16f * density);
            int padV = Math.round(12f * density);

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(padH, padV, padH, padV);

            if(h.iconRes != 0) {
                ImageView icon = new ImageView(context);
                Drawable d = null;
                try {
                    d = context.getDrawable(h.iconRes);
                } catch(Throwable ignored) {
                }
                if(d != null) {
                    icon.setImageDrawable(d);
                    int size = Math.round(24f * density);
                    LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(size, size);
                    ip.rightMargin = Math.round(16f * density);
                    row.addView(icon, ip);
                }
            }

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);

            TextView titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            titleView.setTextColor(textPrimary);
            CharSequence title = h.getTitle(res);
            titleView.setText(title != null ? title : "");
            textCol.addView(titleView);

            CharSequence summary = h.getSummary(res);
            if(summary != null && summary.length() > 0) {
                TextView summaryView = new TextView(context);
                summaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                summaryView.setTextColor(textSecondary);
                summaryView.setText(summary);
                textCol.addView(summaryView);
            }

            row.addView(textCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return row;
        }

        private static int resolveThemeColor(Context ctx, int attr, int fallback) {
            TypedValue tv = new TypedValue();
            if(ctx.getTheme() != null && ctx.getTheme().resolveAttribute(attr, tv, true)) {
                if(tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                    return tv.data;
                }
                if(tv.resourceId != 0) {
                    try {
                        return ctx.getColor(tv.resourceId);
                    } catch(Throwable ignored) {
                    }
                }
            }
            return fallback;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mPreferenceManager = new PreferenceManager(this, 100);

        FrameLayout root = new FrameLayout(this);
        ListView list = new ListView(this);
        list.setId(android.R.id.list);
        root.addView(list, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mFragmentContainer = new FrameLayout(this);
        mFragmentContainer.setId(FRAGMENT_CONTAINER_ID);
        mFragmentContainer.setVisibility(View.GONE);
        root.addView(mFragmentContainer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);

        Intent intent = getIntent();
        String initialFragment = intent != null ? intent.getStringExtra(EXTRA_SHOW_FRAGMENT) : null;
        Bundle initialArgs = intent != null ? intent.getBundleExtra(EXTRA_SHOW_FRAGMENT_ARGUMENTS) : null;
        int initialTitle = intent != null ? intent.getIntExtra(EXTRA_SHOW_FRAGMENT_TITLE, 0) : 0;
        boolean noHeaders = intent != null && intent.getBooleanExtra(EXTRA_NO_HEADERS, false);

        if(initialFragment != null && !initialFragment.isEmpty()) {
            getListView().setVisibility(View.GONE);
            mFragmentContainer.setVisibility(View.VISIBLE);
            if(initialTitle != 0) {
                setTitle(initialTitle);
            }
            switchToHeaderInner(initialFragment, initialArgs);
            return;
        }

        if(!noHeaders) {
            onBuildHeaders(mHeaders);
            if(!mHeaders.isEmpty()) {
                mHeaderAdapter = new HeaderAdapter(this, mHeaders);
                setListAdapter(mHeaderAdapter);
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if(mPreferenceManager != null) {
            mPreferenceManager.dispatchActivityStop();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if(mPreferenceManager != null) {
            mPreferenceManager.dispatchActivityDestroy();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if(mPreferenceManager != null) {
            mPreferenceManager.dispatchActivityResult(requestCode, resultCode, data);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        if(mPreferenceManager != null) {
            mPreferenceManager.dispatchNewIntent(intent);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        PreferenceScreen ps = getPreferenceScreen();
        if(ps != null) {
            Bundle container = new Bundle();
            ps.saveHierarchyState(container);
            outState.putBundle("android:preferences", container);
        }
    }

    @Override
    protected void onRestoreInstanceState(Bundle state) {
        Bundle container = state != null ? state.getBundle("android:preferences") : null;
        if(container != null) {
            PreferenceScreen ps = getPreferenceScreen();
            if(ps != null) {
                ps.restoreHierarchyState(container);
            }
        }
        super.onRestoreInstanceState(state);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if(item != null && item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onBackPressed() {
        super.onBackPressed();
    }

    public boolean hasHeaders() {
        return !mHeaders.isEmpty();
    }

    public boolean isMultiPane() {
        return false;
    }

    public boolean onIsMultiPane() {
        return false;
    }

    public boolean onIsHidingHeaders() {
        return false;
    }

    public Header onGetInitialHeader() {
        return mHeaders.isEmpty() ? null : mHeaders.get(0);
    }

    public Header onGetNewHeader() {
        return null;
    }

    public void onBuildHeaders(List<Header> target) {
    }

    public void invalidateHeaders() {
        mHeaders.clear();
        onBuildHeaders(mHeaders);
        if(mHeaderAdapter != null) {
            mHeaderAdapter.notifyDataSetChanged();
        } else if(!mHeaders.isEmpty()) {
            mHeaderAdapter = new HeaderAdapter(this, mHeaders);
            setListAdapter(mHeaderAdapter);
        }
    }

    public void loadHeadersFromResource(int resid, List<Header> target) {
        if(target == null || resid == 0) {
            return;
        }
        try(XmlResourceParser parser = getResources().getXml(resid)) {
            AttributeSet attrs = Xml.asAttributeSet(parser);
            int type = parser.getEventType();
            while(type != XmlPullParser.END_DOCUMENT && type != XmlPullParser.START_TAG) {
                type = parser.next();
            }
            if(type != XmlPullParser.START_TAG) {
                return;
            }
            final int outerDepth = parser.getDepth();
            Bundle curBundle = null;
            while((type = parser.next()) != XmlPullParser.END_DOCUMENT
                    && (type != XmlPullParser.END_TAG || parser.getDepth() > outerDepth)) {
                if(type != XmlPullParser.START_TAG) {
                    continue;
                }
                if(!"header".equals(parser.getName())) {
                    skipCurrentTag(parser);
                    continue;
                }
                Header header = new Header();
                header.id = attrs.getAttributeResourceValue(ANDROID_NS, "id", (int) HEADER_ID_UNDEFINED);
                header.titleRes = attrs.getAttributeResourceValue(ANDROID_NS, "title", 0);
                if(header.titleRes == 0) {
                    header.title = attrs.getAttributeValue(ANDROID_NS, "title");
                }
                header.summaryRes = attrs.getAttributeResourceValue(ANDROID_NS, "summary", 0);
                if(header.summaryRes == 0) {
                    header.summary = attrs.getAttributeValue(ANDROID_NS, "summary");
                }
                header.breadCrumbTitleRes = attrs.getAttributeResourceValue(ANDROID_NS, "breadCrumbTitle", 0);
                if(header.breadCrumbTitleRes == 0) {
                    header.breadCrumbTitle = attrs.getAttributeValue(ANDROID_NS, "breadCrumbTitle");
                }
                header.breadCrumbShortTitleRes = attrs.getAttributeResourceValue(ANDROID_NS, "breadCrumbShortTitle", 0);
                if(header.breadCrumbShortTitleRes == 0) {
                    header.breadCrumbShortTitle = attrs.getAttributeValue(ANDROID_NS, "breadCrumbShortTitle");
                }
                header.iconRes = attrs.getAttributeResourceValue(ANDROID_NS, "icon", 0);
                header.fragment = attrs.getAttributeValue(ANDROID_NS, "fragment");
                if(curBundle == null) {
                    curBundle = new Bundle();
                }

                final int innerDepth = parser.getDepth();
                while((type = parser.next()) != XmlPullParser.END_DOCUMENT
                        && (type != XmlPullParser.END_TAG || parser.getDepth() > innerDepth)) {
                    if(type != XmlPullParser.START_TAG) {
                        continue;
                    }
                    String tag = parser.getName();
                    if("extra".equals(tag)) {
                        String key = attrs.getAttributeValue(ANDROID_NS, "name");
                        String val = attrs.getAttributeValue(ANDROID_NS, "value");
                        if(key != null) {
                            curBundle.putString(key, val);
                        }
                        skipCurrentTag(parser);
                    } else if("intent".equals(tag)) {
                        header.intent = Intent.parseIntent(getResources(), parser, attrs);
                    } else {
                        skipCurrentTag(parser);
                    }
                }
                if(!curBundle.isEmpty()) {
                    header.fragmentArguments = curBundle;
                    curBundle = null;
                }
                target.add(header);
            }
        } catch(Exception e) {
            System.err.println("[layoutlib] Failed to load preference headers: " + e.getMessage());
        }
    }

    private static void skipCurrentTag(XmlPullParser parser) throws Exception {
        int outerDepth = parser.getDepth();
        int type;
        while((type = parser.next()) != XmlPullParser.END_DOCUMENT
                && (type != XmlPullParser.END_TAG || parser.getDepth() > outerDepth)) {
        }
    }

    protected boolean isValidFragment(String fragmentName) {
        return true;
    }

    @Override
    protected void onListItemClick(ListView l, View v, int position, long id) {
        super.onListItemClick(l, v, position, id);
        if(position >= 0 && position < mHeaders.size()) {
            onHeaderClick(mHeaders.get(position), position);
        }
    }

    public void onHeaderClick(Header header, int position) {
        if(header == null) {
            return;
        }
        if(header.fragment != null && !header.fragment.isEmpty()) {
            switchToHeader(header);
        } else if(header.intent != null) {
            startActivity(header.intent);
        }
    }

    public Intent onBuildStartFragmentIntent(String fragmentName, Bundle args, int titleRes, int shortTitleRes) {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.setClass(this, getClass());
        intent.putExtra(EXTRA_SHOW_FRAGMENT, fragmentName);
        intent.putExtra(EXTRA_SHOW_FRAGMENT_ARGUMENTS, args);
        intent.putExtra(EXTRA_SHOW_FRAGMENT_TITLE, titleRes);
        intent.putExtra(EXTRA_SHOW_FRAGMENT_SHORT_TITLE, shortTitleRes);
        intent.putExtra(EXTRA_NO_HEADERS, true);
        return intent;
    }

    public void startWithFragment(String fragmentName, Bundle args, android.app.Fragment resultTo,
            int resultRequestCode) {
        startWithFragment(fragmentName, args, resultTo, resultRequestCode, 0, 0);
    }

    public void startWithFragment(String fragmentName, Bundle args, android.app.Fragment resultTo,
            int resultRequestCode, int titleRes, int shortTitleRes) {
        Intent intent = onBuildStartFragmentIntent(fragmentName, args, titleRes, shortTitleRes);
        if(resultTo == null) {
            startActivity(intent);
        } else {
            resultTo.startActivityForResult(intent, resultRequestCode);
        }
    }

    public void showBreadCrumbs(CharSequence title, CharSequence shortTitle) {
        if(title != null && title.length() > 0) {
            setTitle(title);
        }
    }

    public void setParentTitle(CharSequence title, CharSequence shortTitle, View.OnClickListener listener) {
    }

    public void setListFooter(View view) {
    }

    public void switchToHeader(String fragmentName, Bundle args) {
        startWithFragment(fragmentName, args, null, 0);
    }

    public void switchToHeader(Header header) {
        if(header == null || header.fragment == null) {
            return;
        }
        startWithFragment(header.fragment, header.fragmentArguments, null, 0,
            header.breadCrumbTitleRes != 0 ? header.breadCrumbTitleRes : header.titleRes,
            header.breadCrumbShortTitleRes);
    }

    private void switchToHeaderInner(String fragmentName, Bundle args) {
        if(!isValidFragment(fragmentName)) {
            throw new IllegalArgumentException("Invalid fragment for this activity: " + fragmentName);
        }
        Fragment frag = null;
        try {
            Class<?> cls = getClassLoader().loadClass(fragmentName);
            frag = (Fragment) cls.getDeclaredConstructor().newInstance();
        } catch(Exception e) {
            frag = Fragment.instantiate(this, fragmentName, args);
        }
        if(args != null) {
            frag.setArguments(args);
        }
        FragmentTransaction tx = getFragmentManager().beginTransaction();
        tx.replace(FRAGMENT_CONTAINER_ID, frag);
        tx.commitAllowingStateLoss();
        getFragmentManager().executePendingTransactions();
    }

    public void startPreferenceFragment(Fragment fragment, boolean push) {
        if(fragment == null || mFragmentContainer == null) {
            return;
        }
        getListView().setVisibility(View.GONE);
        mFragmentContainer.setVisibility(View.VISIBLE);
        FragmentTransaction tx = getFragmentManager().beginTransaction();
        tx.replace(FRAGMENT_CONTAINER_ID, fragment);
        if(push) {
            tx.addToBackStack(":android:prefs");
        }
        tx.commitAllowingStateLoss();
    }

    public void startPreferencePanel(String fragmentClass, Bundle args, int titleRes,
            CharSequence titleText, Fragment resultTo, int resultRequestCode) {
        startWithFragment(fragmentClass, args, resultTo, resultRequestCode, titleRes, 0);
    }

    public void finishPreferencePanel(Fragment caller, int resultCode, Intent resultData) {
        setResult(resultCode, resultData);
        finish();
    }

    @Override
    public boolean onPreferenceStartFragment(PreferenceFragment caller, Preference pref) {
        startPreferencePanel(pref.getFragment(), pref.getExtras(), pref.getTitleRes(),
            pref.getTitle(), null, 0);
        return true;
    }

    public PreferenceManager getPreferenceManager() {
        return mPreferenceManager;
    }

    public void setPreferenceScreen(PreferenceScreen preferenceScreen) {
        if(mPreferenceManager != null && mPreferenceManager.setPreferences(preferenceScreen)
                && preferenceScreen != null) {
            PreferenceScreen ps = getPreferenceScreen();
            if(ps != null && getListView() != null) {
                ps.bind(getListView());
            }
        }
    }

    public PreferenceScreen getPreferenceScreen() {
        return mPreferenceManager != null ? mPreferenceManager.getPreferenceScreen() : null;
    }

    public void addPreferencesFromIntent(Intent intent) {
        if(mPreferenceManager != null && intent != null) {
            setPreferenceScreen(mPreferenceManager.inflateFromIntent(intent, getPreferenceScreen()));
        }
    }

    public void addPreferencesFromResource(int preferencesResId) {
        if(mPreferenceManager != null) {
            setPreferenceScreen(mPreferenceManager.inflateFromResource(
                this, preferencesResId, getPreferenceScreen()));
        }
    }

    public boolean onPreferenceTreeClick(PreferenceScreen preferenceScreen, Preference preference) {
        return false;
    }

    public Preference findPreference(CharSequence key) {
        return mPreferenceManager != null ? mPreferenceManager.findPreference(key) : null;
    }
}
