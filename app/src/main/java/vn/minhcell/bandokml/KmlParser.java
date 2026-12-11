package vn.minhcell.bandokml;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Đọc file KML / KMZ: điểm, đường, vùng (polygon), gx:Track, thư mục, style, ExtendedData. */
public class KmlParser {

    public static final int DEFAULT_POINT = 0xFFE53935;
    public static final int DEFAULT_LINE = 0xFF1E88E5;

    public static class Style {
        boolean hasIcon, hasLine, hasPoly;
        int iconColor, lineColor, polyColor;
        float lineWidth;
        String iconHref;
        boolean polyFill = true, polyOutline = true;
    }

    public static class Placemark {
        public String name = "", description = "", folder = "", file = "";
        public String styleUrl;
        public Style inlineStyle;
        public final LinkedHashMap<String, String> data = new LinkedHashMap<>();
        public final List<double[]> points = new ArrayList<>();          // {lat, lon}
        public final List<List<double[]>> lines = new ArrayList<>();
        public final List<List<double[]>> polygons = new ArrayList<>();
        public int pointColor = DEFAULT_POINT, lineColor = DEFAULT_LINE, polyColor = 0x401E88E5;
        public float lineWidth = 3f;
        public boolean polyOutline = true;
        public int folderIdx;
    }

    public static class Result {
        public final List<Placemark> placemarks = new ArrayList<>();
    }

    public static Result parse(byte[] data, String label) throws Exception {
        Result r = new Result();
        if (data.length > 4 && data[0] == 'P' && data[1] == 'K') {
            ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(data));
            ZipEntry e;
            byte[] chosen = null;
            while ((e = z.getNextEntry()) != null) {
                String n = e.getName().toLowerCase(Locale.ROOT);
                if (!e.isDirectory() && n.endsWith(".kml")) {
                    byte[] b = readAll(z);
                    if (chosen == null || n.endsWith("doc.kml")) chosen = b;
                    if (n.endsWith("doc.kml")) break;
                }
            }
            z.close();
            if (chosen == null) throw new Exception("File KMZ không chứa file .kml");
            data = chosen;
        }
        InputStream in;
        String enc = null;
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            in = new ByteArrayInputStream(data, 3, data.length - 3);
            enc = "UTF-8";
        } else {
            in = new ByteArrayInputStream(data);
        }
        parseXml(in, enc, r, label);
        return r;
    }

    public static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    private static String local(String n) {
        int i = n.indexOf(':');
        return i >= 0 ? n.substring(i + 1) : n;
    }

    private static String attr(XmlPullParser p, String name) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            if (local(p.getAttributeName(i)).equals(name)) return p.getAttributeValue(i);
        }
        return null;
    }

    private static String folderPath(String label, List<String> stack) {
        StringBuilder sb = new StringBuilder();
        int used = 0;
        for (String s : stack) {
            if (s == null || s.isEmpty()) continue;
            if (s.equalsIgnoreCase(label)) continue;
            if (used >= 2) break;
            sb.append(" › ").append(s);
            used++;
        }
        return label + sb;
    }

    private static void parseXml(InputStream in, String enc, Result r, String label) throws Exception {
        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        p.setInput(in, enc);

        Map<String, Style> styles = new HashMap<>();
        Map<String, String> styleMaps = new HashMap<>();
        ArrayList<String> stack = new ArrayList<>();
        ArrayList<String> folderStack = new ArrayList<>();
        int startIdx = r.placemarks.size();

        Placemark pm = null;
        Style style = null;
        String styleId = null, subStyle = null;
        String smId = null, pairKey = null, pairUrl = null;
        String dataName = null, geom = null;
        boolean outer = true;
        List<double[]> track = null;
        StringBuilder text = new StringBuilder();

        int ev = p.getEventType();
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                String t = local(p.getName());
                text.setLength(0);
                stack.add(t);
                switch (t) {
                    case "Document":
                    case "Folder":
                        folderStack.add("");
                        break;
                    case "Placemark":
                        pm = new Placemark();
                        pm.file = label;
                        pm.folder = folderPath(label, folderStack);
                        break;
                    case "Style":
                        style = new Style();
                        styleId = attr(p, "id");
                        break;
                    case "StyleMap":
                        smId = attr(p, "id");
                        break;
                    case "Pair":
                        pairKey = null;
                        pairUrl = null;
                        break;
                    case "IconStyle":
                    case "LineStyle":
                    case "PolyStyle":
                        subStyle = t;
                        break;
                    case "Data":
                    case "SimpleData":
                        dataName = attr(p, "name");
                        break;
                    case "Point":
                    case "LineString":
                    case "LinearRing":
                        geom = t;
                        break;
                    case "outerBoundaryIs":
                        outer = true;
                        break;
                    case "innerBoundaryIs":
                        outer = false;
                        break;
                    case "Track":
                        track = new ArrayList<>();
                        break;
                }
            } else if (ev == XmlPullParser.TEXT) {
                text.append(p.getText());
            } else if (ev == XmlPullParser.END_TAG) {
                String t = local(p.getName());
                if (!stack.isEmpty()) stack.remove(stack.size() - 1);
                String parent = stack.isEmpty() ? "" : stack.get(stack.size() - 1);
                String s = text.toString().trim();
                switch (t) {
                    case "name":
                        if (parent.equals("Placemark") && pm != null) pm.name = s;
                        else if ((parent.equals("Folder") || parent.equals("Document")) && !folderStack.isEmpty())
                            folderStack.set(folderStack.size() - 1, s);
                        break;
                    case "description":
                        if (parent.equals("Placemark") && pm != null) pm.description = s;
                        break;
                    case "styleUrl":
                        if (parent.equals("Placemark") && pm != null) pm.styleUrl = s;
                        else if (parent.equals("Pair")) pairUrl = s;
                        break;
                    case "key":
                        if (parent.equals("Pair")) pairKey = s;
                        break;
                    case "Pair":
                        if (smId != null && "normal".equals(pairKey) && pairUrl != null) styleMaps.put(smId, pairUrl);
                        break;
                    case "StyleMap":
                        smId = null;
                        break;
                    case "color":
                        if (style != null && subStyle != null) {
                            Integer c = kmlColor(s);
                            if (c != null) {
                                if (subStyle.equals("IconStyle")) { style.iconColor = c; style.hasIcon = true; }
                                else if (subStyle.equals("LineStyle")) { style.lineColor = c; style.hasLine = true; }
                                else { style.polyColor = c; style.hasPoly = true; }
                            }
                        }
                        break;
                    case "width":
                        if (style != null && "LineStyle".equals(subStyle)) {
                            try { style.lineWidth = Float.parseFloat(s); } catch (Exception ignored) { }
                        }
                        break;
                    case "fill":
                        if (style != null && "PolyStyle".equals(subStyle)) style.polyFill = !"0".equals(s);
                        break;
                    case "outline":
                        if (style != null && "PolyStyle".equals(subStyle)) style.polyOutline = !"0".equals(s);
                        break;
                    case "href":
                        if (style != null && "IconStyle".equals(subStyle)) style.iconHref = s;
                        break;
                    case "IconStyle":
                    case "LineStyle":
                    case "PolyStyle":
                        subStyle = null;
                        break;
                    case "Style":
                        if (style != null) {
                            if (parent.equals("Placemark") && pm != null) pm.inlineStyle = style;
                            else if (parent.equals("Pair") && smId != null) {
                                String gen = "__" + smId + "_" + (pairKey == null ? "x" : pairKey);
                                styles.put(gen, style);
                                pairUrl = "#" + gen;
                            } else if (styleId != null) styles.put(styleId, style);
                        }
                        style = null;
                        styleId = null;
                        break;
                    case "value":
                        if (parent.equals("Data") && pm != null && dataName != null) pm.data.put(dataName, s);
                        break;
                    case "SimpleData":
                        if (pm != null && dataName != null) pm.data.put(dataName, s);
                        dataName = null;
                        break;
                    case "Data":
                        dataName = null;
                        break;
                    case "coordinates":
                        if (pm != null) {
                            List<double[]> pts = parseCoords(s);
                            if (!pts.isEmpty()) {
                                if ("Point".equals(geom)) pm.points.add(pts.get(0));
                                else if ("LineString".equals(geom)) {
                                    if (pts.size() == 1) pm.points.add(pts.get(0)); else pm.lines.add(pts);
                                } else if ("LinearRing".equals(geom)) {
                                    if (stack.contains("Polygon")) { if (outer) pm.polygons.add(pts); }
                                    else pm.lines.add(pts);
                                }
                            }
                        }
                        break;
                    case "coord":
                        if (track != null) {
                            double[] c = parseSpace(s);
                            if (c != null) track.add(c);
                        }
                        break;
                    case "Track":
                        if (pm != null && track != null && !track.isEmpty()) {
                            if (track.size() == 1) pm.points.add(track.get(0)); else pm.lines.add(track);
                        }
                        track = null;
                        break;
                    case "Point":
                    case "LineString":
                    case "LinearRing":
                        geom = null;
                        break;
                    case "Placemark":
                        if (pm != null && (!pm.points.isEmpty() || !pm.lines.isEmpty() || !pm.polygons.isEmpty()))
                            r.placemarks.add(pm);
                        pm = null;
                        break;
                    case "Document":
                    case "Folder":
                        if (!folderStack.isEmpty()) folderStack.remove(folderStack.size() - 1);
                        break;
                }
                text.setLength(0);
            }
            ev = p.next();
        }

        for (int i = startIdx; i < r.placemarks.size(); i++) resolve(r.placemarks.get(i), styles, styleMaps);
    }

    private static String stripHash(String u) {
        int h = u.lastIndexOf('#');
        return h >= 0 ? u.substring(h + 1) : u;
    }

    private static void resolve(Placemark pm, Map<String, Style> styles, Map<String, String> maps) {
        Style ref = null;
        if (pm.styleUrl != null) {
            String id = stripHash(pm.styleUrl);
            String m = maps.get(id);
            ref = m != null ? styles.get(stripHash(m)) : styles.get(id);
        }
        boolean[] polySet = {false};
        boolean[] lineSet = {false};
        apply(pm, ref, polySet, lineSet);
        apply(pm, pm.inlineStyle, polySet, lineSet);
        if (!polySet[0]) pm.polyColor = (pm.lineColor & 0x00FFFFFF) | 0x40000000;
        pm.inlineStyle = null;
    }

    private static void apply(Placemark pm, Style s, boolean[] polySet, boolean[] lineSet) {
        if (s == null) return;
        Integer hint = hrefColor(s.iconHref);
        if (s.hasIcon) {
            int c = s.iconColor | 0xFF000000;
            if ((c & 0x00FFFFFF) == 0x00FFFFFF && hint != null) c = hint;
            pm.pointColor = c;
        } else if (hint != null) pm.pointColor = hint;
        if (s.hasLine) { pm.lineColor = s.lineColor; lineSet[0] = true; }
        if (s.lineWidth > 0) pm.lineWidth = s.lineWidth;
        if (s.hasPoly) { pm.polyColor = s.polyColor; polySet[0] = true; }
        if (!s.polyFill) { pm.polyColor = 0; polySet[0] = true; }
        if (!s.polyOutline) pm.polyOutline = false;
    }

    private static Integer hrefColor(String h) {
        if (h == null) return null;
        String s = h.toLowerCase(Locale.ROOT);
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        if (s.contains("red")) return 0xFFE53935;
        if (s.contains("ylw") || s.contains("yellow")) return 0xFFFDD835;
        if (s.contains("grn") || s.contains("green")) return 0xFF43A047;
        if (s.contains("blu")) return 0xFF1E88E5;
        if (s.contains("purple")) return 0xFF8E24AA;
        if (s.contains("pink")) return 0xFFEC407A;
        if (s.contains("orange")) return 0xFFFB8C00;
        if (s.contains("wht") || s.contains("white")) return 0xFFFAFAFA;
        return null;
    }

    /** KML: aabbggrr -> Android: aarrggbb */
    static Integer kmlColor(String s) {
        if (s == null) return null;
        s = s.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.isEmpty() || s.length() > 8) return null;
        try {
            long v = Long.parseLong(s, 16);
            int a = s.length() <= 6 ? 255 : (int) (v >> 24) & 255;
            int b = (int) (v >> 16) & 255;
            int g = (int) (v >> 8) & 255;
            int r = (int) v & 255;
            return (a << 24) | (r << 16) | (g << 8) | b;
        } catch (Exception e) {
            return null;
        }
    }

    static List<double[]> parseCoords(String s) {
        List<double[]> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        s = s.replaceAll("\\s*,\\s*", ",");
        for (String tup : s.split("\\s+")) {
            if (tup.isEmpty()) continue;
            String[] a = tup.split(",");
            if (a.length < 2) continue;
            try {
                double lon = Double.parseDouble(a[0]);
                double lat = Double.parseDouble(a[1]);
                if (lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180) out.add(new double[]{lat, lon});
            } catch (Exception ignored) { }
        }
        return out;
    }

    private static double[] parseSpace(String s) {
        String[] a = s.trim().split("[\\s,]+");
        if (a.length < 2) return null;
        try {
            double lon = Double.parseDouble(a[0]);
            double lat = Double.parseDouble(a[1]);
            if (lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180) return new double[]{lat, lon};
        } catch (Exception ignored) { }
        return null;
    }
}
