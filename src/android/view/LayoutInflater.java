package android.view;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.text.InputType;
import android.util.AttributeSet;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.Switch;
import android.widget.TextView;
import mapk.apk.ApkPackage;
import mapk.apk.BinaryXmlParser;
import mapk.apk.ResourceTable;
import java.io.IOException;
import java.lang.reflect.Constructor;

public class LayoutInflater {
    private static final int ATTR_BACKGROUND = 0x010100d4;
    private static final int ATTR_TEXT_SIZE = 0x01010095;
    private static final int ATTR_TEXT_COLOR = 0x01010098;
    private static final int ATTR_GRAVITY = 0x010100af;
    private static final int ATTR_PADDING = 0x010100d5;
    private static final int ATTR_BUTTON_STYLE = 0x01010048;

    private final Context context;

    private LayoutInflater(Context context) {
        this.context = context;
    }

    public static LayoutInflater from(Context context) {
        return new LayoutInflater(context);
    }

    public View inflate(int resource, ViewGroup root) {
        return inflate(resource, root, root != null);
    }

    public View inflate(int resource, ViewGroup root, boolean attachToRoot) {
        Resources res = context.getResources();
        ApkPackage apk = res.getApk();
        String path = res.getTable().getResourcePath(resource);
        if(path == null || apk == null) {
            throw new Resources.NotFoundException("Layout resource not found: 0x" + Integer.toHexString(resource));
        }
        try {
            byte[] xmlBytes = apk.readEntry(path);
            if(xmlBytes == null) {
                throw new Resources.NotFoundException("Missing layout entry: " + path);
            }
            BinaryXmlParser.XmlNode rootNode = BinaryXmlParser.parse(xmlBytes);
            View view = inflateNode(rootNode, root);
            if(root != null && attachToRoot) {
                root.addView(view);
            }
            return view;
        } catch(IOException e) {
            throw new RuntimeException("Failed to inflate layout: " + path, e);
        }
    }

    private View inflateNode(BinaryXmlParser.XmlNode node, ViewGroup parent) {
        ResourceTable table = context.getResources().getTable();
        float density = context.getResources().getDisplayMetrics().density;
        AttributeSet.BinaryAttributeSet attrs = new AttributeSet.BinaryAttributeSet(node, table);

        View view = createViewFromTag(node.tag, attrs);
        applyThemeDefaults(view, parent == null, table, density);
        applyCommonAttributes(view, attrs, table, density);
        view.setLayoutParams(buildLayoutParams(parent, attrs, table, density));

        if(view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for(BinaryXmlParser.XmlNode child : node.children) {
                View childView = inflateNode(child, vg);
                vg.addView(childView);
            }
        }
        return view;
    }

    private View createViewFromTag(String tag, AttributeSet attrs) {
        String[] candidates = tag.contains(".")
            ? new String[] {tag}
            : new String[] {"android.widget." + tag, "android.view." + tag, "android.webkit." + tag};

        ClassLoader cl = context.getClassLoader();
        for(String name : candidates) {
            try {
                Class<?> cls = Class.forName(name, true, cl);
                if(!View.class.isAssignableFrom(cls)) {
                    continue;
                }
                try {
                    Constructor<?> c2 = cls.getConstructor(Context.class, AttributeSet.class);
                    return (View) c2.newInstance(context, attrs);
                } catch(NoSuchMethodException ignored) {
                    Constructor<?> c1 = cls.getConstructor(Context.class);
                    return (View) c1.newInstance(context);
                }
            } catch(ClassNotFoundException ignored) {
                //try next prefix
            } catch(Exception e) {
                throw new RuntimeException("Failed to instantiate view <" + tag + ">", e);
            }
        }
        throw new RuntimeException("Unknown view tag in layout: <" + tag + ">");
    }

    private static void applyThemeDefaults(View view, boolean isRoot, ResourceTable table, float density) {
        if(view.getContext() == null || view.getContext().getMapkHost() == null) {
            return;
        }
        int themeId = 0;
        if(view.getContext() instanceof Activity) {
            themeId = ((Activity) view.getContext()).getThemeResId();
        }
        if(themeId == 0) {
            themeId = view.getContext().getMapkHost().getApkPackage().manifest.themeResId;
        }
        if(themeId == 0) {
            return;
        }
        if(isRoot) {
            Integer rootBg = table.resolveStyleColor(themeId, ATTR_BACKGROUND);
            if(rootBg != null) {
                view.setBackgroundColor(rootBg);
            }
        }
        if(view instanceof TextView) {
            TextView tv = (TextView) view;
            Integer tc = table.resolveStyleColor(themeId, ATTR_TEXT_COLOR);
            if(tc != null) {
                tv.setTextColor(tc);
            }
            Integer tsPx = table.resolveStyleDimensionPx(themeId, ATTR_TEXT_SIZE, density);
            if(tsPx != null) {
                tv.setTextSize(tsPx / Math.max(1f, density));
            }
            ResourceTable.StyleValue gravVal = table.resolveStyleAttr(themeId, ATTR_GRAVITY);
            if(gravVal != null && (gravVal.valueType == BinaryXmlParser.TYPE_INT_DEC
                    || gravVal.valueType == BinaryXmlParser.TYPE_INT_HEX)) {
                tv.setGravity(gravVal.valueData);
            }
        }
        if(view instanceof Button) {
            ResourceTable.StyleValue btnStyleRef = table.resolveStyleAttr(themeId, ATTR_BUTTON_STYLE);
            if(btnStyleRef != null && btnStyleRef.valueType == BinaryXmlParser.TYPE_REFERENCE) {
                int btnStyleId = btnStyleRef.valueData;
                Integer btnBg = table.resolveStyleColor(btnStyleId, ATTR_BACKGROUND);
                if(btnBg != null) {
                    view.setBackgroundColor(btnBg);
                }
                Integer btnTextColor = table.resolveStyleColor(btnStyleId, ATTR_TEXT_COLOR);
                if(btnTextColor != null) {
                    ((Button) view).setTextColor(btnTextColor);
                }
                Integer btnPad = table.resolveStyleDimensionPx(btnStyleId, ATTR_PADDING, density);
                if(btnPad != null) {
                    view.setPadding(btnPad, btnPad, btnPad, btnPad);
                }
            }
        }
    }

    private static void applyCommonAttributes(View view, AttributeSet.BinaryAttributeSet attrs,
            ResourceTable table, float density) {
        int id = attrs.getAttributeResourceValue(null, "id", View.NO_ID);
        if(id != View.NO_ID) {
            view.setId(id);
        }

        String vis = attrs.getAttributeValue(null, "visibility");
        if(vis != null) {
            if("gone".equals(vis) || "2".equals(vis)) {
                view.setVisibility(View.GONE);
            } else if("invisible".equals(vis) || "1".equals(vis)) {
                view.setVisibility(View.INVISIBLE);
            } else {
                view.setVisibility(View.VISIBLE);
            }
        }

        BinaryXmlParser.XmlAttribute bgAttr = attrs.findAttribute("background");
        if(bgAttr != null) {
            Integer color = resolveColor(bgAttr, table);
            if(color != null) {
                view.setBackgroundColor(color);
            } else if(bgAttr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
                Drawable d = view.getContext().getResources().getDrawable(bgAttr.valueData);
                if(d != null) {
                    view.setBackground(d);
                }
            }
        }

        int pad = resolveDimension(attrs.findAttribute("padding"), table, density, 0);
        int padL = resolveDimension(attrs.findAttribute("paddingLeft"), table, density, pad);
        int padT = resolveDimension(attrs.findAttribute("paddingTop"), table, density, pad);
        int padR = resolveDimension(attrs.findAttribute("paddingRight"), table, density, pad);
        int padB = resolveDimension(attrs.findAttribute("paddingBottom"), table, density, pad);
        if(padL != 0 || padT != 0 || padR != 0 || padB != 0) {
            view.setPadding(padL, padT, padR, padB);
        }

        if(view instanceof LinearLayout) {
            LinearLayout ll = (LinearLayout) view;
            String orient = attrs.getAttributeValue(null, "orientation");
            if("vertical".equals(orient) || "1".equals(orient)) {
                ll.setOrientation(LinearLayout.VERTICAL);
            } else if("horizontal".equals(orient) || "0".equals(orient)) {
                ll.setOrientation(LinearLayout.HORIZONTAL);
            }
            String grav = attrs.getAttributeValue(null, "gravity");
            if(grav != null) {
                ll.setGravity(Gravity.parse(grav));
            }
        }

        if(view instanceof TextView) {
            TextView tv = (TextView) view;
            String text = attrs.getAttributeValue(null, "text");
            if(text != null) {
                tv.setText(text);
            }
            String hint = attrs.getAttributeValue(null, "hint");
            if(hint != null) {
                tv.setHint(hint);
            }
            BinaryXmlParser.XmlAttribute sizeAttr = attrs.findAttribute("textSize");
            if(sizeAttr != null) {
                int px = resolveDimension(sizeAttr, table, density, 14);
                tv.setTextSize(px / Math.max(1f, density));
            }
            Integer textColor = resolveColor(attrs.findAttribute("textColor"), table);
            if(textColor != null) {
                tv.setTextColor(textColor);
            }
            String style = attrs.getAttributeValue(null, "textStyle");
            if(style != null && (style.contains("bold") || "1".equals(style))) {
                tv.setBold(true);
            }
            String grav = attrs.getAttributeValue(null, "gravity");
            if(grav != null) {
                tv.setGravity(Gravity.parse(grav));
            }
            if(attrs.findAttribute("singleLine") != null) {
                tv.setSingleLine(attrs.getAttributeBooleanValue(null, "singleLine", false));
            }
            if(attrs.findAttribute("maxLines") != null) {
                tv.setMaxLines(attrs.getAttributeIntValue(null, "maxLines", Integer.MAX_VALUE));
            }
            String inputType = attrs.getAttributeValue(null, "inputType");
            if(inputType != null && inputType.contains("textUri")) {
                tv.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            }
        }

        if(view instanceof CompoundButton) {
            if(attrs.findAttribute("checked") != null) {
                ((CompoundButton) view).setChecked(attrs.getAttributeBooleanValue(null, "checked", false));
            }
        }

        if(view instanceof ImageView) {
            BinaryXmlParser.XmlAttribute srcAttr = attrs.findAttribute("src");
            if(srcAttr != null && srcAttr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
                ((ImageView) view).setImageResource(srcAttr.valueData);
            }
        }
    }

    private static ViewGroup.LayoutParams buildLayoutParams(ViewGroup parent,
            AttributeSet.BinaryAttributeSet attrs, ResourceTable table, float density) {
        int w = resolveLayoutSize(attrs.findAttribute("layout_width"), table, density, ViewGroup.LayoutParams.WRAP_CONTENT);
        int h = resolveLayoutSize(attrs.findAttribute("layout_height"), table, density, ViewGroup.LayoutParams.WRAP_CONTENT);

        int mAll = resolveDimension(attrs.findAttribute("layout_margin"), table, density, 0);
        int mL = resolveDimension(attrs.findAttribute("layout_marginLeft"), table, density, mAll);
        int mT = resolveDimension(attrs.findAttribute("layout_marginTop"), table, density, mAll);
        int mR = resolveDimension(attrs.findAttribute("layout_marginRight"), table, density, mAll);
        int mB = resolveDimension(attrs.findAttribute("layout_marginBottom"), table, density, mAll);

        if(parent instanceof LinearLayout) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.weight = attrs.getAttributeFloatValue(null, "layout_weight", 0f);
            String lg = attrs.getAttributeValue(null, "layout_gravity");
            if(lg != null) {
                lp.gravity = Gravity.parse(lg);
            }
            lp.setMargins(mL, mT, mR, mB);
            return lp;
        }
        if(parent instanceof FrameLayout) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
            String lg = attrs.getAttributeValue(null, "layout_gravity");
            if(lg != null) {
                lp.gravity = Gravity.parse(lg);
            }
            lp.setMargins(mL, mT, mR, mB);
            return lp;
        }
        if(parent instanceof RelativeLayout) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(w, h);
            lp.setMargins(mL, mT, mR, mB);
            return lp;
        }
        ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(w, h);
        lp.setMargins(mL, mT, mR, mB);
        return lp;
    }

    private static int resolveLayoutSize(BinaryXmlParser.XmlAttribute attr, ResourceTable table, float density, int defVal) {
        if(attr == null) {
            return defVal;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_INT_DEC) {
            return attr.valueData;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_DIMENSION) {
            return ResourceTable.decodeDimensionPx(attr.valueData, density);
        }
        if(attr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
            Integer px = table.getDimensionPx(attr.valueData, density);
            if(px != null) {
                return px;
            }
        }
        if(attr.rawString != null) {
            if("match_parent".equals(attr.rawString) || "fill_parent".equals(attr.rawString)) {
                return ViewGroup.LayoutParams.MATCH_PARENT;
            }
            if("wrap_content".equals(attr.rawString)) {
                return ViewGroup.LayoutParams.WRAP_CONTENT;
            }
            return parseDimenText(attr.rawString, density, defVal);
        }
        return defVal;
    }

    private static int resolveDimension(BinaryXmlParser.XmlAttribute attr, ResourceTable table, float density, int defVal) {
        if(attr == null) {
            return defVal;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_DIMENSION) {
            return ResourceTable.decodeDimensionPx(attr.valueData, density);
        }
        if(attr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
            Integer px = table.getDimensionPx(attr.valueData, density);
            if(px != null) {
                return px;
            }
        }
        if(attr.rawString != null) {
            return parseDimenText(attr.rawString, density, defVal);
        }
        return defVal;
    }

    private static int parseDimenText(String raw, float density, int defVal) {
        String s = raw.trim().toLowerCase();
        try {
            if(s.endsWith("dp") || s.endsWith("sp")) {
                return Math.round(Float.parseFloat(s.substring(0, s.length() - 2)) * density);
            }
            if(s.endsWith("dip")) {
                return Math.round(Float.parseFloat(s.substring(0, s.length() - 3)) * density);
            }
            if(s.endsWith("px")) {
                return Math.round(Float.parseFloat(s.substring(0, s.length() - 2)));
            }
            return Integer.parseInt(s);
        } catch(NumberFormatException e) {
            return defVal;
        }
    }

    private static Integer resolveColor(BinaryXmlParser.XmlAttribute attr, ResourceTable table) {
        if(attr == null) {
            return null;
        }
        if(attr.valueType >= BinaryXmlParser.TYPE_FIRST_COLOR_INT
                && attr.valueType <= BinaryXmlParser.TYPE_LAST_COLOR_INT) {
            return attr.valueData;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
            return table.getColor(attr.valueData);
        }
        if(attr.rawString != null && attr.rawString.startsWith("#")) {
            try {
                return Color.parseColor(attr.rawString);
            } catch(IllegalArgumentException e) {
                return null;
            }
        }
        return null;
    }
}
