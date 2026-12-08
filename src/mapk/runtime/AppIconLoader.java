package mapk.runtime;

import android.graphics.Color;
import mapk.apk.ApkPackage;
import mapk.apk.BinaryXmlParser;
import mapk.apk.ResourceTable;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.Paint;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

public final class AppIconLoader {
    private static final int APP_ICON_SIZE = 1024;
    private static final double MAC_TILE_RATIO = 824.0 / 1024.0;
    private static final double ADAPTIVE_LAYER_SCALE = 108.0 / 72.0;
    private static final double SQUIRCLE_EXPONENT = 4.9;

    public static final class LoadedIcon {
        public final BufferedImage image;
        public final String sourcePath;
        public final int resId;
        public final boolean adaptive;
        public final BufferedImage adaptiveBackground;
        public final BufferedImage adaptiveForeground;

        public LoadedIcon(BufferedImage image, String sourcePath, int resId) {
            this(image, sourcePath, resId, false, null, null);
        }

        public LoadedIcon(BufferedImage image, String sourcePath, int resId, boolean adaptive) {
            this(image, sourcePath, resId, adaptive, null, null);
        }

        public LoadedIcon(BufferedImage image, String sourcePath, int resId, boolean adaptive,
                BufferedImage adaptiveBackground, BufferedImage adaptiveForeground) {
            this.image = image;
            this.sourcePath = sourcePath;
            this.resId = resId;
            this.adaptive = adaptive;
            this.adaptiveBackground = adaptiveBackground;
            this.adaptiveForeground = adaptiveForeground;
        }
    }

    private AppIconLoader() {
    }

    public static LoadedIcon loadAppIcon(ApkPackage apk) {
        if(apk == null) {
            return null;
        }
        for(int resId : apk.manifest.getIconCandidateResIds()) {
            LoadedIcon loaded = loadAppIconForResId(apk, resId, APP_ICON_SIZE);
            if(loaded != null && loaded.image != null) {
                return loaded;
            }
        }
        return null;
    }

    public static BufferedImage loadDrawableImage(ApkPackage apk, int resId, int targetSize) {
        if(apk == null || resId == 0) {
            return null;
        }
        LoadedIcon loaded = loadIconForResId(apk, resId, targetSize, 0, false);
        return loaded != null ? loaded.image : null;
    }

    public static void paintSplash(Graphics2D g2, LoadedIcon icon, int width, int height, java.awt.Color fallbackBg) {
        if(g2 == null || width < 1 || height < 1) {
            return;
        }
        g2.setColor(fallbackBg != null ? fallbackBg : java.awt.Color.WHITE);
        g2.fillRect(0, 0, width, height);
        if(icon == null) {
            return;
        }
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        if(icon.adaptive && (icon.adaptiveBackground != null || icon.adaptiveForeground != null)) {
            if(icon.adaptiveBackground != null) {
                int bw = Math.max(1, icon.adaptiveBackground.getWidth());
                int bh = Math.max(1, icon.adaptiveBackground.getHeight());
                double scale = Math.max((double) width / bw, (double) height / bh);
                int dw = Math.max(width, (int) Math.ceil(bw * scale));
                int dh = Math.max(height, (int) Math.ceil(bh * scale));
                int dx = (width - dw) / 2;
                int dy = (height - dh) / 2;
                g2.drawImage(icon.adaptiveBackground, dx, dy, dw, dh, null);
            }
            if(icon.adaptiveForeground != null) {
                int fgSize = Math.max(128, Math.min(288, (int) Math.round(Math.min(width, height) * 0.55)));
                int fx = (width - fgSize) / 2;
                int fy = (height - fgSize) / 2;
                g2.drawImage(icon.adaptiveForeground, fx, fy, fgSize, fgSize, null);
            }
            return;
        }
        if(icon.image != null) {
            int iconSize = Math.max(96, Math.min(180, (int) Math.round(Math.min(width, height) * 0.34)));
            int ix = (width - iconSize) / 2;
            int iy = (height - iconSize) / 2;
            g2.drawImage(icon.image, ix, iy, iconSize, iconSize, null);
        }
    }

    private static LoadedIcon loadAppIconForResId(ApkPackage apk, int resId, int targetSize) {
        if(apk == null || resId == 0) {
            return null;
        }
        List<ResourceTable.ResEntry> entries = apk.resources.getResourceEntriesSorted(resId);
        if(entries.isEmpty()) {
            return null;
        }

        List<ResourceTable.ResEntry> xmlEntries = new ArrayList<>();
        List<ResourceTable.ResEntry> rasterEntries = new ArrayList<>();
        for(ResourceTable.ResEntry entry : entries) {
            String lower = entry.stringValue.toLowerCase();
            if(lower.endsWith(".xml")) {
                xmlEntries.add(entry);
            } else if(isSupportedRaster(lower)) {
                rasterEntries.add(entry);
            }
        }

        //prefer adaptive-icon xml over pre-rendered legacy mipmap pngs
        int layerSize = Math.max(targetSize,
            (int) Math.round(targetSize * MAC_TILE_RATIO * ADAPTIVE_LAYER_SCALE));
        for(ResourceTable.ResEntry entry : xmlEntries) {
            try {
                byte[] bytes = apk.readEntry(entry.stringValue);
                if(bytes == null) {
                    continue;
                }
                BinaryXmlParser.XmlNode root = BinaryXmlParser.parse(bytes);
                if(root != null && "adaptive-icon".equals(root.tag)) {
                    BufferedImage[] layers = extractAdaptiveLayers(apk, root, layerSize, 1);
                    if(layers != null && (layers[0] != null || layers[1] != null)) {
                        BufferedImage composited = composeMacAdaptiveIcon(layers[0], layers[1], targetSize);
                        return new LoadedIcon(composited, entry.stringValue, resId, true, layers[0], layers[1]);
                    }
                }
            } catch(Exception ignored) {
                //try next candidate
            }
        }

        int tileSize = Math.max(1, (int) Math.round(targetSize * MAC_TILE_RATIO));
        for(ResourceTable.ResEntry entry : xmlEntries) {
            try {
                byte[] bytes = apk.readEntry(entry.stringValue);
                if(bytes == null) {
                    continue;
                }
                BufferedImage rendered = renderXmlDrawable(apk, bytes, tileSize, 1, false);
                if(rendered != null) {
                    BufferedImage composited = composeMacLegacyIcon(rendered, targetSize);
                    return new LoadedIcon(composited, entry.stringValue, resId, false);
                }
            } catch(Exception ignored) {
                //try next candidate
            }
        }

        for(ResourceTable.ResEntry entry : rasterEntries) {
            try {
                byte[] bytes = apk.readEntry(entry.stringValue);
                if(bytes == null) {
                    continue;
                }
                BufferedImage img = decodeRaster(bytes, entry.stringValue);
                if(img != null) {
                    BufferedImage composited = composeMacLegacyIcon(img, targetSize);
                    return new LoadedIcon(composited, entry.stringValue, resId, false);
                }
            } catch(IOException ignored) {
                //try next candidate
            }
        }
        return null;
    }

    private static LoadedIcon loadIconForResId(ApkPackage apk, int resId, int targetSize, int depth, boolean preferXml) {
        if(apk == null || resId == 0 || depth >= 6) {
            return null;
        }
        List<ResourceTable.ResEntry> entries = apk.resources.getResourceEntriesSorted(resId);
        if(entries.isEmpty()) {
            return null;
        }

        List<ResourceTable.ResEntry> rasterEntries = new ArrayList<>();
        List<ResourceTable.ResEntry> xmlEntries = new ArrayList<>();
        for(ResourceTable.ResEntry entry : entries) {
            String lower = entry.stringValue.toLowerCase();
            if(lower.endsWith(".xml")) {
                xmlEntries.add(entry);
            } else if(isSupportedRaster(lower)) {
                rasterEntries.add(entry);
            }
        }

        if(preferXml) {
            for(ResourceTable.ResEntry entry : xmlEntries) {
                try {
                    byte[] bytes = apk.readEntry(entry.stringValue);
                    if(bytes == null) {
                        continue;
                    }
                    BufferedImage rendered = renderXmlDrawable(apk, bytes, targetSize, depth + 1, true);
                    if(rendered != null) {
                        return new LoadedIcon(rendered, entry.stringValue, resId);
                    }
                } catch(Exception ignored) {
                    //try next candidate
                }
            }
        }

        LoadedIcon bestRaster = null;
        for(ResourceTable.ResEntry entry : rasterEntries) {
            try {
                byte[] bytes = apk.readEntry(entry.stringValue);
                if(bytes == null) {
                    continue;
                }
                BufferedImage img = decodeRaster(bytes, entry.stringValue);
                if(img != null) {
                    bestRaster = new LoadedIcon(img, entry.stringValue, resId);
                    break;
                }
            } catch(IOException ignored) {
                //try next candidate
            }
        }

        if(bestRaster != null) {
            int maxDim = Math.max(bestRaster.image.getWidth(), bestRaster.image.getHeight());
            if(preferXml || maxDim >= 96 || xmlEntries.isEmpty()) {
                return bestRaster;
            }
        }

        if(!preferXml) {
            for(ResourceTable.ResEntry entry : xmlEntries) {
                try {
                    byte[] bytes = apk.readEntry(entry.stringValue);
                    if(bytes == null) {
                        continue;
                    }
                    BufferedImage rendered = renderXmlDrawable(apk, bytes, targetSize, depth + 1, false);
                    if(rendered != null) {
                        return new LoadedIcon(rendered, entry.stringValue, resId);
                    }
                } catch(Exception ignored) {
                    //try next candidate
                }
            }
        }

        return bestRaster;
    }

    private static BufferedImage renderDrawableRef(ApkPackage apk, int resId, int size, int depth, boolean preferXml) {
        if(apk == null || resId == 0 || depth >= 6) {
            return null;
        }
        Integer color = resolveColorResource(apk.resources, resId);
        if(color != null) {
            return solidImage(size, color);
        }
        LoadedIcon loaded = loadIconForResId(apk, resId, size, depth + 1, preferXml);
        return loaded != null ? loaded.image : null;
    }

    private static boolean isSupportedRaster(String lowerPath) {
        return lowerPath.endsWith(".png")
            || lowerPath.endsWith(".jpg")
            || lowerPath.endsWith(".jpeg")
            || lowerPath.endsWith(".gif")
            || lowerPath.endsWith(".webp");
    }

    private static BufferedImage decodeRaster(byte[] bytes, String path) throws IOException {
        if(bytes == null || bytes.length < 1) {
            return null;
        }
        String lower = path != null ? path.toLowerCase() : "";
        BufferedImage img = null;
        if(lower.endsWith(".webp")) {
            img = decodeWebpWithSips(bytes);
        } else {
            try(ByteArrayInputStream in = new ByteArrayInputStream(bytes)) {
                img = ImageIO.read(in);
            }
        }
        if(img == null) {
            return null;
        }
        if(lower.endsWith(".9.png") && img.getWidth() > 2 && img.getHeight() > 2) {
            int w = img.getWidth() - 2;
            int h = img.getHeight() - 2;
            BufferedImage cropped = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = cropped.createGraphics();
            try {
                g2.drawImage(img, 0, 0, w, h, 1, 1, img.getWidth() - 1, img.getHeight() - 1, null);
            } finally {
                g2.dispose();
            }
            return cropped;
        }
        return img;
    }

    private static BufferedImage decodeWebpWithSips(byte[] webpBytes) {
        Path tmpIn = null;
        Path tmpOut = null;
        try {
            tmpIn = Files.createTempFile("mapk-webp-", ".webp");
            tmpOut = Files.createTempFile("mapk-webp-", ".png");
            Files.write(tmpIn, webpBytes);
            int exit = runCmd("sips", "-s", "format", "png", tmpIn.toString(), "--out", tmpOut.toString());
            if(exit == 0 && Files.isRegularFile(tmpOut)) {
                return ImageIO.read(tmpOut.toFile());
            }
        } catch(Exception ignored) {
            //webp decode unavailable
        } finally {
            if(tmpIn != null) {
                try {
                    Files.deleteIfExists(tmpIn);
                } catch(IOException ignored) {
                    //ignore cleanup
                }
            }
            if(tmpOut != null) {
                try {
                    Files.deleteIfExists(tmpOut);
                } catch(IOException ignored) {
                    //ignore cleanup
                }
            }
        }
        return null;
    }

    private static BufferedImage renderXmlDrawable(ApkPackage apk, byte[] xmlBytes, int size, int depth, boolean preferXml) {
        if(depth >= 6) {
            return null;
        }
        BinaryXmlParser.XmlNode root = BinaryXmlParser.parse(xmlBytes);
        if(root == null) {
            return null;
        }
        return renderXmlNode(apk, root, size, depth, preferXml);
    }

    private static BufferedImage renderXmlNode(ApkPackage apk, BinaryXmlParser.XmlNode node, int size, int depth, boolean preferXml) {
        if(node == null || depth >= 6) {
            return null;
        }
        switch(node.tag) {
            case "adaptive-icon":
                return renderAdaptiveIcon(apk, node, size, depth);
            case "vector":
                return renderVector(apk, node, size);
            case "shape":
                return renderShape(apk, node, size);
            case "bitmap": {
                int srcId = getRefAttr(node, "src");
                return renderDrawableRef(apk, srcId, size, depth, preferXml);
            }
            case "inset": {
                return renderInset(apk, node, size, depth, preferXml);
            }
            case "layer-list":
                return renderLayerList(apk, node, size, depth, preferXml);
            default:
                return null;
        }
    }

    private static BufferedImage renderInset(ApkPackage apk, BinaryXmlParser.XmlNode node, int size, int depth, boolean preferXml) {
        float all = resolveInsetPx(node, "inset", apk.resources, size);
        float left = node.getAttribute("insetLeft") != null
            ? resolveInsetPx(node, "insetLeft", apk.resources, size) : all;
        float top = node.getAttribute("insetTop") != null
            ? resolveInsetPx(node, "insetTop", apk.resources, size) : all;
        float right = node.getAttribute("insetRight") != null
            ? resolveInsetPx(node, "insetRight", apk.resources, size) : all;
        float bottom = node.getAttribute("insetBottom") != null
            ? resolveInsetPx(node, "insetBottom", apk.resources, size) : all;
        left = Math.max(0f, Math.min(size * 0.45f, left));
        top = Math.max(0f, Math.min(size * 0.45f, top));
        right = Math.max(0f, Math.min(size * 0.45f, right));
        bottom = Math.max(0f, Math.min(size * 0.45f, bottom));
        float innerW = Math.max(1f, size - left - right);
        float innerH = Math.max(1f, size - top - bottom);
        int childSize = Math.max(1, Math.round(Math.max(innerW, innerH)));

        BufferedImage childImg = null;
        int drawId = getRefAttr(node, "drawable");
        if(drawId != 0) {
            childImg = renderDrawableRef(apk, drawId, childSize, depth, preferXml);
        } else if(!node.children.isEmpty()) {
            childImg = renderXmlNode(apk, node.children.get(0), childSize, depth + 1, preferXml);
        }
        if(childImg == null) {
            return null;
        }
        if(left == 0f && top == 0f && right == 0f && bottom == 0f) {
            return childImg;
        }
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = out.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g2.drawImage(childImg, Math.round(left), Math.round(top),
                Math.round(innerW), Math.round(innerH), null);
        } finally {
            g2.dispose();
        }
        return out;
    }

    private static float resolveInsetPx(BinaryXmlParser.XmlNode node, String attrName, ResourceTable table, int size) {
        BinaryXmlParser.XmlAttribute attr = node.getAttribute(attrName);
        if(attr == null) {
            return 0f;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_FRACTION) {
            float mantissa = (attr.valueData >> 8);
            int radix = (attr.valueData >> 4) & 0x03;
            float[] radixMult = {1.0f, 1.0f / (1 << 7), 1.0f / (1 << 15), 1.0f / (1 << 23)};
            return mantissa * radixMult[radix] * size;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_DIMENSION) {
            return ResourceTable.decodeDimensionPx(attr.valueData, 1.0f) * (size / 108.0f);
        }
        return resolveAttrFloat(node, attrName, table, 0f) * (size / 108.0f);
    }

    private static BufferedImage[] extractAdaptiveLayers(ApkPackage apk, BinaryXmlParser.XmlNode root, int layerSize, int depth) {
        BufferedImage bg = null;
        BufferedImage fg = null;
        for(BinaryXmlParser.XmlNode child : root.children) {
            if("background".equals(child.tag)) {
                bg = resolveLayerNode(apk, child, layerSize, depth, true);
            } else if("foreground".equals(child.tag)) {
                fg = resolveLayerNode(apk, child, layerSize, depth, true);
            }
        }
        return new BufferedImage[]{bg, fg};
    }

    private static BufferedImage renderAdaptiveIcon(ApkPackage apk, BinaryXmlParser.XmlNode root, int size, int depth) {
        int layerSize = Math.max(size, (int) Math.round(size * ADAPTIVE_LAYER_SCALE));
        BufferedImage[] layers = extractAdaptiveLayers(apk, root, layerSize, depth);
        BufferedImage bg = layers[0];
        BufferedImage fg = layers[1];
        if(bg == null && fg == null) {
            return null;
        }
        double drawSize = size * ADAPTIVE_LAYER_SCALE;
        double offset = (size - drawSize) / 2.0;
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = out.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            int arc = Math.round(size * 0.22f);
            g2.setClip(new RoundRectangle2D.Float(0, 0, size, size, arc, arc));
            int dx = (int) Math.round(offset);
            int dw = (int) Math.round(drawSize);
            if(bg != null) {
                g2.drawImage(bg, dx, dx, dw, dw, null);
            }
            if(fg != null) {
                g2.drawImage(fg, dx, dx, dw, dw, null);
            }
        } finally {
            g2.dispose();
        }
        return out;
    }

    private static BufferedImage composeMacAdaptiveIcon(BufferedImage bg, BufferedImage fg, int size) {
        double tileSize = size * MAC_TILE_RATIO;
        double margin = (size - tileSize) / 2.0;
        double drawSize = tileSize * ADAPTIVE_LAYER_SCALE;
        double drawOffset = margin - (drawSize - tileSize) / 2.0;
        int dx = (int) Math.round(drawOffset);
        int dy = dx;
        int dw = (int) Math.round(drawSize);
        int dh = dw;

        boolean bgVisible = hasVisiblePixels(bg);
        boolean fgHasTransparency = fg != null && !isFullyOpaque(fg);

        BufferedImage layers = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D lg = layers.createGraphics();
        try {
            lg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            lg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            lg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            if(bg != null) {
                lg.drawImage(bg, dx, dy, dw, dh, null);
            }
            if(bgVisible && fgHasTransparency) {
                //subtle elevation shadow separating foreground glyph from adaptive background
                BufferedImage fgLayer = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
                Graphics2D fgG = fgLayer.createGraphics();
                try {
                    fgG.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    fgG.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                    fgG.drawImage(fg, dx, dy, dw, dh, null);
                } finally {
                    fgG.dispose();
                }
                BufferedImage fgShadow = createBlurredShadow(fgLayer, 2);
                int shadowDy = Math.max(1, (int) Math.round(tileSize * 0.008));
                lg.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.14f));
                lg.drawImage(fgShadow, 0, shadowDy, size, size, null);
                lg.setComposite(AlphaComposite.SrcOver);
            }
            if(fg != null) {
                lg.drawImage(fg, dx, dy, dw, dh, null);
            }
        } finally {
            lg.dispose();
        }

        Shape squircle = createMacSquircle(margin, margin, tileSize);
        BufferedImage tile = maskToSquircle(layers, squircle, size, bgVisible, margin, tileSize);
        return addMacDropShadow(tile, size, Math.max(1, (int) Math.round(size * 0.012)), 0.24f);
    }

    private static BufferedImage composeMacLegacyIcon(BufferedImage src, int size) {
        if(src == null) {
            return new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        }
        double tileSize = size * MAC_TILE_RATIO;
        double margin = (size - tileSize) / 2.0;

        BufferedImage trimmed = trimTransparentBounds(src);
        if(isOpaqueSquare(trimmed)) {
            BufferedImage layers = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D lg = layers.createGraphics();
            try {
                lg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                lg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                int sw = Math.max(1, trimmed.getWidth());
                int sh = Math.max(1, trimmed.getHeight());
                double scale = Math.max(tileSize / sw, tileSize / sh);
                int dw = Math.max(1, (int) Math.round(sw * scale));
                int dh = Math.max(1, (int) Math.round(sh * scale));
                int dx = (int) Math.round((size - dw) / 2.0);
                int dy = (int) Math.round((size - dh) / 2.0);
                lg.drawImage(trimmed, dx, dy, dw, dh, null);
            } finally {
                lg.dispose();
            }
            Shape squircle = createMacSquircle(margin, margin, tileSize);
            BufferedImage tile = maskToSquircle(layers, squircle, size, true, margin, tileSize);
            return addMacDropShadow(tile, size, Math.max(1, (int) Math.round(size * 0.012)), 0.24f);
        }

        BufferedImage fitted = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D fg = fitted.createGraphics();
        try {
            fg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            fg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            fg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            int sw = Math.max(1, src.getWidth());
            int sh = Math.max(1, src.getHeight());
            double scale = Math.min(tileSize / sw, tileSize / sh);
            int dw = Math.max(1, (int) Math.round(sw * scale));
            int dh = Math.max(1, (int) Math.round(sh * scale));
            int dx = (int) Math.round((size - dw) / 2.0);
            int dy = (int) Math.round((size - dh) / 2.0);
            fg.drawImage(src, dx, dy, dw, dh, null);
        } finally {
            fg.dispose();
        }
        return addMacDropShadow(fitted, size, Math.max(1, (int) Math.round(size * 0.010)), 0.20f);
    }

    private static Shape createMacSquircle(double x, double y, double size) {
        double half = size / 2.0;
        double cx = x + half;
        double cy = y + half;
        double exp = 2.0 / SQUIRCLE_EXPONENT;
        int steps = 256;
        Path2D.Double path = new Path2D.Double();
        for(int i = 0; i < steps; i++) {
            double theta = (2.0 * Math.PI * i) / steps;
            double cos = Math.cos(theta);
            double sin = Math.sin(theta);
            double px = cx + half * Math.signum(cos) * Math.pow(Math.abs(cos), exp);
            double py = cy + half * Math.signum(sin) * Math.pow(Math.abs(sin), exp);
            if(i == 0) {
                path.moveTo(px, py);
            } else {
                path.lineTo(px, py);
            }
        }
        path.closePath();
        return path;
    }

    private static BufferedImage maskToSquircle(BufferedImage layers, Shape squircle, int size,
            boolean drawRim, double margin, double tileSize) {
        BufferedImage tile = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = tile.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.setColor(java.awt.Color.WHITE);
            g2.fill(squircle);

            g2.setComposite(AlphaComposite.SrcIn);
            g2.drawImage(layers, 0, 0, null);

            if(drawRim) {
                double inset = Math.max(0.5, size / 1024.0 * 0.75);
                Shape rimShape = createMacSquircle(margin + inset, margin + inset, tileSize - inset * 2.0);
                float strokeWidth = Math.max(1.0f, size / 512.0f);
                g2.setComposite(AlphaComposite.SrcAtop);
                g2.setStroke(new BasicStroke(strokeWidth));
                g2.setPaint(new LinearGradientPaint(
                    0f, (float) margin,
                    0f, (float) (margin + tileSize),
                    new float[]{0f, 0.35f, 0.7f, 1f},
                    new java.awt.Color[]{
                        new java.awt.Color(255, 255, 255, 72),
                        new java.awt.Color(255, 255, 255, 0),
                        new java.awt.Color(0, 0, 0, 0),
                        new java.awt.Color(0, 0, 0, 36)
                    }
                ));
                g2.draw(rimShape);
            }
        } finally {
            g2.dispose();
        }
        return tile;
    }

    private static BufferedImage addMacDropShadow(BufferedImage tile, int size, int shadowOffsetY, float shadowAlpha) {
        BufferedImage shadow = createBlurredShadow(tile, 2);
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = out.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, shadowAlpha));
            g2.drawImage(shadow, 0, shadowOffsetY, size, size, null);
            g2.setComposite(AlphaComposite.SrcOver);
            g2.drawImage(tile, 0, 0, null);
        } finally {
            g2.dispose();
        }
        return out;
    }

    private static BufferedImage createBlurredShadow(BufferedImage src, int radius) {
        int smallSize = 128;
        BufferedImage small = new BufferedImage(smallSize, smallSize, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = small.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(src, 0, 0, smallSize, smallSize, null);
            g2.setComposite(AlphaComposite.SrcIn);
            g2.setColor(java.awt.Color.BLACK);
            g2.fillRect(0, 0, smallSize, smallSize);
        } finally {
            g2.dispose();
        }
        int[] pixels = ((DataBufferInt) small.getRaster().getDataBuffer()).getData();
        int[] tmp = new int[pixels.length];
        for(int pass = 0; pass < 3; pass++) {
            boxBlurAlpha(pixels, tmp, smallSize, smallSize, radius);
            boxBlurAlpha(tmp, pixels, smallSize, smallSize, radius);
        }
        return small;
    }

    private static void boxBlurAlpha(int[] src, int[] dst, int w, int h, int r) {
        int diam = r * 2 + 1;
        //horizontal pass into dst, then vertical pass on transpose-equivalent indexing
        int[] horiz = new int[src.length];
        for(int y = 0; y < h; y++) {
            int row = y * w;
            int sum = 0;
            for(int k = -r; k <= r; k++) {
                int x = Math.max(0, Math.min(w - 1, k));
                sum += (src[row + x] >>> 24);
            }
            for(int x = 0; x < w; x++) {
                int a = Math.min(255, sum / diam);
                horiz[row + x] = (a << 24);
                int removeX = Math.max(0, x - r);
                int addX = Math.min(w - 1, x + r + 1);
                sum += (src[row + addX] >>> 24) - (src[row + removeX] >>> 24);
            }
        }
        for(int x = 0; x < w; x++) {
            int sum = 0;
            for(int k = -r; k <= r; k++) {
                int y = Math.max(0, Math.min(h - 1, k));
                sum += (horiz[y * w + x] >>> 24);
            }
            for(int y = 0; y < h; y++) {
                int a = Math.min(255, sum / diam);
                dst[y * w + x] = (a << 24);
                int removeY = Math.max(0, y - r);
                int addY = Math.min(h - 1, y + r + 1);
                sum += (horiz[addY * w + x] >>> 24) - (horiz[removeY * w + x] >>> 24);
            }
        }
    }

    private static boolean hasVisiblePixels(BufferedImage img) {
        if(img == null) {
            return false;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        int stepX = Math.max(1, w / 32);
        int stepY = Math.max(1, h / 32);
        for(int y = 0; y < h; y += stepY) {
            for(int x = 0; x < w; x += stepX) {
                if(((img.getRGB(x, y) >>> 24) & 0xFF) > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isFullyOpaque(BufferedImage img) {
        if(img == null) {
            return false;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        int stepX = Math.max(1, w / 24);
        int stepY = Math.max(1, h / 24);
        for(int y = 0; y < h; y += stepY) {
            for(int x = 0; x < w; x += stepX) {
                if(((img.getRGB(x, y) >>> 24) & 0xFF) < 250) {
                    return false;
                }
            }
        }
        return true;
    }

    private static BufferedImage trimTransparentBounds(BufferedImage img) {
        if(img == null || img.getWidth() < 2 || img.getHeight() < 2) {
            return img;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        for(int y = 0; y < h; y++) {
            for(int x = 0; x < w; x++) {
                if(((img.getRGB(x, y) >>> 24) & 0xFF) > 8) {
                    if(x < minX) {
                        minX = x;
                    }
                    if(x > maxX) {
                        maxX = x;
                    }
                    if(y < minY) {
                        minY = y;
                    }
                    if(y > maxY) {
                        maxY = y;
                    }
                }
            }
        }
        if(maxX < minX || maxY < minY) {
            return img;
        }
        if(minX == 0 && minY == 0 && maxX == w - 1 && maxY == h - 1) {
            return img;
        }
        return img.getSubimage(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private static boolean isOpaqueSquare(BufferedImage img) {
        if(img == null || img.getWidth() < 1 || img.getHeight() < 1) {
            return false;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        int ix = Math.max(0, Math.min(w - 1, Math.round(w * 0.02f)));
        int iy = Math.max(0, Math.min(h - 1, Math.round(h * 0.02f)));
        int[][] pts = {
            {0, 0}, {w - 1, 0}, {0, h - 1}, {w - 1, h - 1},
            {ix, iy}, {w - 1 - ix, iy}, {ix, h - 1 - iy}, {w - 1 - ix, h - 1 - iy}
        };
        for(int[] p : pts) {
            if(((img.getRGB(p[0], p[1]) >>> 24) & 0xFF) < 240) {
                return false;
            }
        }
        return true;
    }

    private static BufferedImage renderLayerList(ApkPackage apk, BinaryXmlParser.XmlNode root, int size, int depth, boolean preferXml) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = out.createGraphics();
        boolean drewAny = false;
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            for(BinaryXmlParser.XmlNode child : root.children) {
                if(!"item".equals(child.tag)) {
                    continue;
                }
                BufferedImage layer = resolveLayerNode(apk, child, size, depth, preferXml);
                if(layer != null) {
                    g2.drawImage(layer, 0, 0, size, size, null);
                    drewAny = true;
                }
            }
        } finally {
            g2.dispose();
        }
        return drewAny ? out : null;
    }

    private static BufferedImage resolveLayerNode(ApkPackage apk, BinaryXmlParser.XmlNode node, int size, int depth, boolean preferXml) {
        BinaryXmlParser.XmlAttribute drawAttr = node.getAttribute("drawable");
        if(drawAttr != null) {
            if(drawAttr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
                return renderDrawableRef(apk, drawAttr.valueData, size, depth, preferXml);
            }
            if(drawAttr.valueType >= BinaryXmlParser.TYPE_FIRST_COLOR_INT
                    && drawAttr.valueType <= BinaryXmlParser.TYPE_LAST_COLOR_INT) {
                return solidImage(size, drawAttr.valueData);
            }
        }
        if(!node.children.isEmpty()) {
            return renderXmlNode(apk, node.children.get(0), size, depth + 1, preferXml);
        }
        return null;
    }

    private static BufferedImage solidImage(int size, int argb) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        try {
            g2.setColor(new java.awt.Color(argb, true));
            g2.fillRect(0, 0, size, size);
        } finally {
            g2.dispose();
        }
        return img;
    }

    private static BufferedImage renderShape(ApkPackage apk, BinaryXmlParser.XmlNode root, int size) {
        String shapeKind = root.getAttributeString("shape", apk.resources);
        Integer solidColor = null;
        Integer startColor = null;
        Integer endColor = null;
        float radius = 0f;

        for(BinaryXmlParser.XmlNode child : root.children) {
            if("solid".equals(child.tag)) {
                solidColor = resolveNodeColor(child, "color", apk.resources);
            } else if("gradient".equals(child.tag)) {
                startColor = resolveNodeColor(child, "startColor", apk.resources);
                endColor = resolveNodeColor(child, "endColor", apk.resources);
            } else if("corners".equals(child.tag)) {
                radius = resolveAttrFloat(child, "radius", apk.resources, 0f);
            }
        }

        if(solidColor == null && (startColor == null || endColor == null)) {
            return null;
        }
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = out.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Paint paint = solidColor != null
                ? new java.awt.Color(solidColor, true)
                : new GradientPaint(0, 0, new java.awt.Color(startColor, true),
                    size, size, new java.awt.Color(endColor, true));
            g2.setPaint(paint);
            if("oval".equals(shapeKind) || "1".equals(shapeKind)) {
                g2.fill(new Ellipse2D.Float(0, 0, size, size));
            } else if(radius > 0f) {
                float scaledArc = Math.min(size, radius * 2f * (size / 48f));
                g2.fill(new RoundRectangle2D.Float(0, 0, size, size, scaledArc, scaledArc));
            } else {
                g2.fillRect(0, 0, size, size);
            }
        } finally {
            g2.dispose();
        }
        return out;
    }

    private static BufferedImage renderVector(ApkPackage apk, BinaryXmlParser.XmlNode root, int size) {
        float vpW = resolveAttrFloat(root, "viewportWidth", apk.resources, 24f);
        float vpH = resolveAttrFloat(root, "viewportHeight", apk.resources, 24f);
        if(vpW <= 0f) {
            vpW = 24f;
        }
        if(vpH <= 0f) {
            vpH = 24f;
        }
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = out.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            float scale = Math.min(size / vpW, size / vpH);
            float ox = (size - vpW * scale) / 2f;
            float oy = (size - vpH * scale) / 2f;
            g2.translate(ox, oy);
            g2.scale(scale, scale);
            for(BinaryXmlParser.XmlNode child : root.children) {
                drawVectorNode(apk, g2, child);
            }
        } finally {
            g2.dispose();
        }
        Integer tint = resolveNodeColor(root, "tint", apk.resources);
        if(tint != null) {
            Graphics2D tg = out.createGraphics();
            try {
                tg.setComposite(AlphaComposite.SrcIn);
                tg.setColor(new java.awt.Color(tint, true));
                tg.fillRect(0, 0, size, size);
            } finally {
                tg.dispose();
            }
        }
        return out;
    }

    private static void drawVectorNode(ApkPackage apk, Graphics2D g2, BinaryXmlParser.XmlNode node) {
        ResourceTable table = apk.resources;
        if("group".equals(node.tag)) {
            AffineTransform saved = g2.getTransform();
            Shape savedClip = g2.getClip();
            float tx = resolveAttrFloat(node, "translateX", table, 0f);
            float ty = resolveAttrFloat(node, "translateY", table, 0f);
            float px = resolveAttrFloat(node, "pivotX", table, 0f);
            float py = resolveAttrFloat(node, "pivotY", table, 0f);
            float rot = resolveAttrFloat(node, "rotation", table, 0f);
            float sx = resolveAttrFloat(node, "scaleX", table, 1f);
            float sy = resolveAttrFloat(node, "scaleY", table, 1f);
            if(sx == 0f || sy == 0f) {
                return;
            }
            g2.translate(tx + px, ty + py);
            if(rot != 0f) {
                g2.rotate(Math.toRadians(rot));
            }
            if(sx != 1f || sy != 1f) {
                g2.scale(sx, sy);
            }
            g2.translate(-px, -py);
            for(BinaryXmlParser.XmlNode child : node.children) {
                drawVectorNode(apk, g2, child);
            }
            g2.setClip(savedClip);
            g2.setTransform(saved);
            return;
        }
        if("clip-path".equals(node.tag)) {
            String pathData = node.getAttributeString("pathData", table);
            if(pathData != null && !pathData.isEmpty()) {
                String fillType = node.getAttributeString("fillType", table);
                int winding = ("evenOdd".equals(fillType) || "1".equals(fillType))
                    ? Path2D.WIND_EVEN_ODD
                    : Path2D.WIND_NON_ZERO;
                g2.clip(parseSvgPath(pathData, winding));
            }
            return;
        }
        if(!"path".equals(node.tag)) {
            return;
        }
        String pathData = node.getAttributeString("pathData", table);
        if(pathData == null || pathData.isEmpty()) {
            return;
        }
        String fillType = node.getAttributeString("fillType", table);
        int winding = ("evenOdd".equals(fillType) || "1".equals(fillType))
            ? Path2D.WIND_EVEN_ODD
            : Path2D.WIND_NON_ZERO;
        Path2D.Float path = parseSvgPath(pathData, winding);

        Paint fillPaint = resolveNodePaint(apk, node, "fillColor");
        float fillAlpha = resolveAttrFloat(node, "fillAlpha", table, 1f);
        if(fillPaint != null && !isTransparentColorPaint(fillPaint)) {
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, clamp01(fillAlpha)));
            g2.setPaint(fillPaint);
            g2.fill(path);
        }

        Paint strokePaint = resolveNodePaint(apk, node, "strokeColor");
        float strokeWidth = resolveAttrFloat(node, "strokeWidth", table, 0f);
        float strokeAlpha = resolveAttrFloat(node, "strokeAlpha", table, 1f);
        if(strokePaint != null && !isTransparentColorPaint(strokePaint) && strokeWidth > 0f) {
            int cap = resolveStrokeCap(node.getAttributeString("strokeLineCap", table));
            int join = resolveStrokeJoin(node.getAttributeString("strokeLineJoin", table));
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, clamp01(strokeAlpha)));
            g2.setPaint(strokePaint);
            g2.setStroke(new BasicStroke(strokeWidth, cap, join));
            g2.draw(path);
        }
        g2.setComposite(AlphaComposite.SrcOver);
    }

    private static boolean isTransparentColorPaint(Paint paint) {
        return paint instanceof java.awt.Color && ((java.awt.Color) paint).getAlpha() == 0;
    }

    private static int resolveStrokeCap(String cap) {
        if("1".equals(cap) || "round".equals(cap)) {
            return BasicStroke.CAP_ROUND;
        }
        if("2".equals(cap) || "square".equals(cap)) {
            return BasicStroke.CAP_SQUARE;
        }
        return BasicStroke.CAP_BUTT;
    }

    private static int resolveStrokeJoin(String join) {
        if("1".equals(join) || "round".equals(join)) {
            return BasicStroke.JOIN_ROUND;
        }
        if("2".equals(join) || "bevel".equals(join)) {
            return BasicStroke.JOIN_BEVEL;
        }
        return BasicStroke.JOIN_MITER;
    }

    private static Paint resolveNodePaint(ApkPackage apk, BinaryXmlParser.XmlNode node, String attrName) {
        Integer solid = resolveNodeColor(node, attrName, apk.resources);
        if(solid != null) {
            return new java.awt.Color(solid, true);
        }
        BinaryXmlParser.XmlAttribute attr = node.getAttribute(attrName);
        if(attr == null || attr.valueType != BinaryXmlParser.TYPE_REFERENCE) {
            return null;
        }
        for(ResourceTable.ResEntry entry : apk.resources.getResourceEntriesSorted(attr.valueData)) {
            if(entry.stringValue == null || !entry.stringValue.toLowerCase().endsWith(".xml")) {
                continue;
            }
            try {
                byte[] xmlBytes = apk.readEntry(entry.stringValue);
                if(xmlBytes == null) {
                    continue;
                }
                BinaryXmlParser.XmlNode grad = BinaryXmlParser.parse(xmlBytes);
                if(grad != null && "gradient".equals(grad.tag)) {
                    return buildGradientPaint(apk.resources, grad);
                }
            } catch(Exception ignored) {
                //try next entry
            }
        }
        return null;
    }

    private static Paint buildGradientPaint(ResourceTable table, BinaryXmlParser.XmlNode grad) {
        List<float[]> stops = new ArrayList<>();
        for(BinaryXmlParser.XmlNode child : grad.children) {
            if(!"item".equals(child.tag)) {
                continue;
            }
            Integer c = resolveNodeColor(child, "color", table);
            if(c == null) {
                continue;
            }
            float offset = resolveAttrFloat(child, "offset", table, 0f);
            stops.add(new float[]{offset, Float.intBitsToFloat(c)});
        }
        if(stops.isEmpty()) {
            Integer startC = resolveNodeColor(grad, "startColor", table);
            Integer centerC = resolveNodeColor(grad, "centerColor", table);
            Integer endC = resolveNodeColor(grad, "endColor", table);
            if(startC != null) {
                stops.add(new float[]{0f, Float.intBitsToFloat(startC)});
            }
            if(centerC != null) {
                stops.add(new float[]{0.5f, Float.intBitsToFloat(centerC)});
            }
            if(endC != null) {
                stops.add(new float[]{1f, Float.intBitsToFloat(endC)});
            }
        }
        if(stops.isEmpty()) {
            return null;
        }
        if(stops.size() == 1) {
            return new java.awt.Color(Float.floatToRawIntBits(stops.get(0)[1]), true);
        }
        stops.sort(Comparator.comparingDouble(a -> a[0]));
        float[] fractions = new float[stops.size()];
        java.awt.Color[] colors = new java.awt.Color[stops.size()];
        for(int i = 0; i < stops.size(); i++) {
            fractions[i] = clamp01(stops.get(i)[0]);
            colors[i] = new java.awt.Color(Float.floatToRawIntBits(stops.get(i)[1]), true);
        }
        for(int i = 1; i < fractions.length; i++) {
            if(fractions[i] <= fractions[i - 1]) {
                fractions[i] = Math.min(1f, fractions[i - 1] + 1e-4f);
            }
        }
        for(int i = fractions.length - 2; i >= 0; i--) {
            if(fractions[i] >= fractions[i + 1]) {
                fractions[i] = Math.max(0f, fractions[i + 1] - 1e-4f);
            }
        }
        if(fractions[0] >= fractions[fractions.length - 1]) {
            return colors[0];
        }

        String type = grad.getAttributeString("type", table);
        boolean isRadial = "1".equals(type) || "radial".equals(type);
        try {
            if(isRadial) {
                float cx = resolveAttrFloat(grad, "centerX", table, 0f);
                float cy = resolveAttrFloat(grad, "centerY", table, 0f);
                float radius = resolveAttrFloat(grad, "gradientRadius", table, 0f);
                if(radius > 0f) {
                    return new RadialGradientPaint(cx, cy, radius, fractions, colors);
                }
                return colors[0];
            }
            float sx = resolveAttrFloat(grad, "startX", table, 0f);
            float sy = resolveAttrFloat(grad, "startY", table, 0f);
            float ex = resolveAttrFloat(grad, "endX", table, 0f);
            float ey = resolveAttrFloat(grad, "endY", table, 0f);
            if(sx == ex && sy == ey) {
                return colors[0];
            }
            return new LinearGradientPaint(sx, sy, ex, ey, fractions, colors);
        } catch(IllegalArgumentException e) {
            return colors[0];
        }
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static Path2D.Float parseSvgPath(String d, int winding) {
        Path2D.Float path = new Path2D.Float(winding);
        SvgPathScanner sc = new SvgPathScanner(d);
        char cmd = 0;
        float cx = 0f;
        float cy = 0f;
        float sx = 0f;
        float sy = 0f;
        float lastCtrlX = 0f;
        float lastCtrlY = 0f;
        char prevCmd = 0;

        while(sc.hasMore()) {
            sc.skipWhitespaceAndCommas();
            if(!sc.hasMore()) {
                break;
            }
            char ch = sc.peek();
            if(Character.isLetter(ch)) {
                cmd = ch;
                sc.advance();
                if(cmd == 'Z' || cmd == 'z') {
                    path.closePath();
                    cx = sx;
                    cy = sy;
                    prevCmd = cmd;
                    continue;
                }
            } else if(cmd == 0) {
                break;
            }

            boolean rel = Character.isLowerCase(cmd);
            char upper = Character.toUpperCase(cmd);
            switch(upper) {
                case 'M': {
                    float x = sc.nextFloat();
                    float y = sc.nextFloat();
                    if(rel) {
                        x += cx;
                        y += cy;
                    }
                    path.moveTo(x, y);
                    cx = x;
                    cy = y;
                    sx = x;
                    sy = y;
                    cmd = rel ? 'l' : 'L';
                    break;
                }
                case 'L': {
                    float x = sc.nextFloat();
                    float y = sc.nextFloat();
                    if(rel) {
                        x += cx;
                        y += cy;
                    }
                    path.lineTo(x, y);
                    cx = x;
                    cy = y;
                    break;
                }
                case 'H': {
                    float x = sc.nextFloat();
                    if(rel) {
                        x += cx;
                    }
                    path.lineTo(x, cy);
                    cx = x;
                    break;
                }
                case 'V': {
                    float y = sc.nextFloat();
                    if(rel) {
                        y += cy;
                    }
                    path.lineTo(cx, y);
                    cy = y;
                    break;
                }
                case 'C': {
                    float x1 = sc.nextFloat();
                    float y1 = sc.nextFloat();
                    float x2 = sc.nextFloat();
                    float y2 = sc.nextFloat();
                    float x = sc.nextFloat();
                    float y = sc.nextFloat();
                    if(rel) {
                        x1 += cx;
                        y1 += cy;
                        x2 += cx;
                        y2 += cy;
                        x += cx;
                        y += cy;
                    }
                    path.curveTo(x1, y1, x2, y2, x, y);
                    lastCtrlX = x2;
                    lastCtrlY = y2;
                    cx = x;
                    cy = y;
                    break;
                }
                case 'S': {
                    float x1 = (prevCmd == 'C' || prevCmd == 'c' || prevCmd == 'S' || prevCmd == 's')
                        ? (2f * cx - lastCtrlX) : cx;
                    float y1 = (prevCmd == 'C' || prevCmd == 'c' || prevCmd == 'S' || prevCmd == 's')
                        ? (2f * cy - lastCtrlY) : cy;
                    float x2 = sc.nextFloat();
                    float y2 = sc.nextFloat();
                    float x = sc.nextFloat();
                    float y = sc.nextFloat();
                    if(rel) {
                        x2 += cx;
                        y2 += cy;
                        x += cx;
                        y += cy;
                    }
                    path.curveTo(x1, y1, x2, y2, x, y);
                    lastCtrlX = x2;
                    lastCtrlY = y2;
                    cx = x;
                    cy = y;
                    break;
                }
                case 'Q': {
                    float x1 = sc.nextFloat();
                    float y1 = sc.nextFloat();
                    float x = sc.nextFloat();
                    float y = sc.nextFloat();
                    if(rel) {
                        x1 += cx;
                        y1 += cy;
                        x += cx;
                        y += cy;
                    }
                    path.quadTo(x1, y1, x, y);
                    lastCtrlX = x1;
                    lastCtrlY = y1;
                    cx = x;
                    cy = y;
                    break;
                }
                case 'T': {
                    float x1 = (prevCmd == 'Q' || prevCmd == 'q' || prevCmd == 'T' || prevCmd == 't')
                        ? (2f * cx - lastCtrlX) : cx;
                    float y1 = (prevCmd == 'Q' || prevCmd == 'q' || prevCmd == 'T' || prevCmd == 't')
                        ? (2f * cy - lastCtrlY) : cy;
                    float x = sc.nextFloat();
                    float y = sc.nextFloat();
                    if(rel) {
                        x += cx;
                        y += cy;
                    }
                    path.quadTo(x1, y1, x, y);
                    lastCtrlX = x1;
                    lastCtrlY = y1;
                    cx = x;
                    cy = y;
                    break;
                }
                case 'A': {
                    float rx = sc.nextFloat();
                    float ry = sc.nextFloat();
                    float xRot = sc.nextFloat();
                    boolean largeArc = sc.nextFlag();
                    boolean sweep = sc.nextFlag();
                    float x = sc.nextFloat();
                    float y = sc.nextFloat();
                    if(rel) {
                        x += cx;
                        y += cy;
                    }
                    appendArc(path, cx, cy, x, y, rx, ry, xRot, largeArc, sweep);
                    cx = x;
                    cy = y;
                    break;
                }
                default:
                    return path;
            }
            prevCmd = cmd;
        }
        return path;
    }

    private static void appendArc(Path2D.Float path, float x0, float y0, float x, float y,
            float rxIn, float ryIn, float angleDeg, boolean largeArc, boolean sweep) {
        if(x0 == x && y0 == y) {
            return;
        }
        float rx = Math.abs(rxIn);
        float ry = Math.abs(ryIn);
        if(rx == 0f || ry == 0f) {
            path.lineTo(x, y);
            return;
        }
        double angleRad = Math.toRadians(angleDeg % 360.0);
        double cosA = Math.cos(angleRad);
        double sinA = Math.sin(angleRad);
        double dx2 = (x0 - x) / 2.0;
        double dy2 = (y0 - y) / 2.0;
        double x1 = cosA * dx2 + sinA * dy2;
        double y1 = -sinA * dx2 + cosA * dy2;

        double rx2 = rx * rx;
        double ry2 = ry * ry;
        double x12 = x1 * x1;
        double y12 = y1 * y1;
        double lambda = x12 / rx2 + y12 / ry2;
        if(lambda > 1.0) {
            double scale = Math.sqrt(lambda);
            rx *= scale;
            ry *= scale;
            rx2 = rx * rx;
            ry2 = ry * ry;
        }

        double denom = rx2 * y12 + ry2 * x12;
        double num = Math.max(0.0, rx2 * ry2 - denom);
        double factor = denom > 0.0 ? Math.sqrt(num / denom) : 0.0;
        if(largeArc == sweep) {
            factor = -factor;
        }
        double cx1 = factor * ((rx * y1) / ry);
        double cy1 = factor * (-(ry * x1) / rx);
        double cx = cosA * cx1 - sinA * cy1 + (x0 + x) / 2.0;
        double cy = sinA * cx1 + cosA * cy1 + (y0 + y) / 2.0;

        double startAngle = Math.toDegrees(Math.atan2((y1 - cy1) / ry, (x1 - cx1) / rx));
        double endAngle = Math.toDegrees(Math.atan2((-y1 - cy1) / ry, (-x1 - cx1) / rx));
        double extent = endAngle - startAngle;
        if(sweep && extent < 0) {
            extent += 360.0;
        } else if(!sweep && extent > 0) {
            extent -= 360.0;
        }

        Arc2D.Double arc = new Arc2D.Double(cx - rx, cy - ry, rx * 2.0, ry * 2.0,
            -startAngle, -extent, Arc2D.OPEN);
        AffineTransform rot = AffineTransform.getRotateInstance(angleRad, cx, cy);
        Shape transformed = rot.createTransformedShape(arc);
        path.append(transformed, true);
    }

    private static final class SvgPathScanner {
        private final String s;
        private int pos;

        SvgPathScanner(String s) {
            this.s = s;
        }

        boolean hasMore() {
            return pos < s.length();
        }

        char peek() {
            return s.charAt(pos);
        }

        void advance() {
            pos++;
        }

        void skipWhitespaceAndCommas() {
            while(pos < s.length()) {
                char c = s.charAt(pos);
                if(c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == ',') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        boolean nextFlag() {
            skipWhitespaceAndCommas();
            if(pos >= s.length()) {
                return false;
            }
            char c = s.charAt(pos++);
            return c == '1';
        }

        float nextFloat() {
            skipWhitespaceAndCommas();
            int start = pos;
            if(pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                pos++;
            }
            boolean seenDot = false;
            boolean seenExp = false;
            while(pos < s.length()) {
                char c = s.charAt(pos);
                if(c >= '0' && c <= '9') {
                    pos++;
                } else if(c == '.' && !seenDot && !seenExp) {
                    seenDot = true;
                    pos++;
                } else if((c == 'e' || c == 'E') && !seenExp) {
                    seenExp = true;
                    pos++;
                    if(pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                        pos++;
                    }
                } else {
                    break;
                }
            }
            if(pos == start) {
                return 0f;
            }
            try {
                return Float.parseFloat(s.substring(start, pos));
            } catch(NumberFormatException e) {
                return 0f;
            }
        }
    }

    private static int getRefAttr(BinaryXmlParser.XmlNode node, String attrName) {
        BinaryXmlParser.XmlAttribute attr = node.getAttribute(attrName);
        if(attr != null && attr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
            return attr.valueData;
        }
        return 0;
    }

    private static float resolveAttrFloat(BinaryXmlParser.XmlNode node, String attrName, ResourceTable table, float defVal) {
        BinaryXmlParser.XmlAttribute attr = node.getAttribute(attrName);
        if(attr == null) {
            return defVal;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_FLOAT) {
            return Float.intBitsToFloat(attr.valueData);
        }
        if(attr.valueType == BinaryXmlParser.TYPE_DIMENSION) {
            return ResourceTable.decodeDimensionPx(attr.valueData, 1.0f);
        }
        if(attr.valueType == BinaryXmlParser.TYPE_INT_DEC) {
            return attr.valueData;
        }
        String str = node.getAttributeString(attrName, table);
        if(str != null) {
            String s = str.trim().toLowerCase();
            if(s.endsWith("dp") || s.endsWith("sp") || s.endsWith("px")) {
                s = s.substring(0, s.length() - 2);
            }
            try {
                return Float.parseFloat(s);
            } catch(NumberFormatException ignored) {
                //use default
            }
        }
        return defVal;
    }

    private static Integer resolveColorResource(ResourceTable table, int resId) {
        if(table != null) {
            Integer c = table.getColor(resId);
            if(c != null) {
                return c;
            }
        }
        switch(resId) {
            case 0x0106000b:
                return 0xFFFFFFFF;
            case 0x0106000c:
                return 0xFF000000;
            case 0x0106000d:
                return 0x00000000;
            case 0x01060000:
                return 0xFFAAAAAA;
            default:
                return null;
        }
    }

    private static Integer resolveNodeColor(BinaryXmlParser.XmlNode node, String attrName, ResourceTable table) {
        BinaryXmlParser.XmlAttribute attr = node.getAttribute(attrName);
        if(attr == null) {
            return null;
        }
        if(attr.valueType >= BinaryXmlParser.TYPE_FIRST_COLOR_INT
                && attr.valueType <= BinaryXmlParser.TYPE_LAST_COLOR_INT) {
            return attr.valueData;
        }
        if(attr.valueType == BinaryXmlParser.TYPE_REFERENCE) {
            return resolveColorResource(table, attr.valueData);
        }
        if(attr.rawString != null && attr.rawString.startsWith("#")) {
            try {
                return Color.parseColor(attr.rawString);
            } catch(IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    public static BufferedImage scaleSquare(BufferedImage src, int size) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        if(src == null) {
            return out;
        }
        Graphics2D g2 = out.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            int sw = Math.max(1, src.getWidth());
            int sh = Math.max(1, src.getHeight());
            float scale = Math.min((float) size / sw, (float) size / sh);
            int dw = Math.max(1, Math.round(sw * scale));
            int dh = Math.max(1, Math.round(sh * scale));
            int dx = (size - dw) / 2;
            int dy = (size - dh) / 2;
            g2.drawImage(src, dx, dy, dw, dh, null);
        } finally {
            g2.dispose();
        }
        return out;
    }

    public static boolean writeIcns(BufferedImage source, File outIcns) {
        if(source == null || outIcns == null) {
            return false;
        }
        Path tmpDir = null;
        try {
            tmpDir = Files.createTempDirectory("mapk-icon-");
            Path iconsetDir = tmpDir.resolve("AppIcon.iconset");
            Files.createDirectories(iconsetDir);

            String[] names = {
                "icon_16x16.png", "icon_16x16@2x.png",
                "icon_32x32.png", "icon_32x32@2x.png",
                "icon_128x128.png", "icon_128x128@2x.png",
                "icon_256x256.png", "icon_256x256@2x.png",
                "icon_512x512.png", "icon_512x512@2x.png"
            };
            int[] sizes = {16, 32, 32, 64, 128, 256, 256, 512, 512, 1024};
            for(int i = 0; i < names.length; i++) {
                BufferedImage scaled = scaleSquare(source, sizes[i]);
                ImageIO.write(scaled, "PNG", iconsetDir.resolve(names[i]).toFile());
            }
            int exit = runCmd("iconutil", "-c", "icns", iconsetDir.toString(), "-o", outIcns.getAbsolutePath());
            return exit == 0 && outIcns.isFile();
        } catch(Exception e) {
            return false;
        } finally {
            if(tmpDir != null) {
                deleteRecursively(tmpDir);
            }
        }
    }

    private static int runCmd(String... args) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(args)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start();
        return p.waitFor();
    }

    private static void deleteRecursively(Path dir) {
        try(Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch(IOException ignored) {
                    //ignore cleanup
                }
            });
        } catch(IOException ignored) {
            //ignore cleanup
        }
    }
}
