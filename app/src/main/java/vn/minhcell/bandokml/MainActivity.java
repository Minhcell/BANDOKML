package vn.minhcell.bandokml;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.MapTileProviderBasic;
import org.osmdroid.tileprovider.modules.IArchiveFile;
import org.osmdroid.tileprovider.modules.OfflineTileProvider;
import org.osmdroid.tileprovider.tilesource.FileBasedTileSource;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.util.MapTileIndex;
import org.osmdroid.views.overlay.TilesOverlay;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Overlay;
import org.osmdroid.views.overlay.Polygon;
import org.osmdroid.views.overlay.Polyline;
import org.osmdroid.views.overlay.ScaleBarOverlay;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_OPEN = 1, REQ_OFFLINE = 3, REQ_LOC = 10;
    private static final int M_OPEN = 1, M_SEARCH = 2, M_LAYERS = 3, M_BASE = 4, M_LOC = 5, M_FIT = 6, M_CLEAR = 7, M_LABEL = 8, M_ABOUT = 9;

    static class Loaded {
        String label;
        File file;
        KmlParser.Result res;
    }

    static class Shape {
        final Overlay ov;
        final int folder;

        Shape(Overlay ov, int folder) {
            this.ov = ov;
            this.folder = folder;
        }
    }

    private MapView map;
    private PointsOverlay ptsOverlay;
    private MyLocationNewOverlay myLoc;
    private boolean locOn = false;
    private TextView status;
    private SharedPreferences prefs;
    private float dens;

    private final ArrayList<Loaded> loaded = new ArrayList<>();
    private final ArrayList<String> folders = new ArrayList<>();
    private boolean[] visible = new boolean[0];
    private int[] counts = new int[0];
    private final ArrayList<KmlParser.Placemark> allPms = new ArrayList<>();
    private final ArrayList<String> searchIdx = new ArrayList<>();
    private final ArrayList<Shape> shapes = new ArrayList<>();

    private final ArrayList<TilesOverlay> labelOvs = new ArrayList<>();

    /** Nguồn ảnh Esri (thứ tự z/y/x). */
    static class EsriSource extends OnlineTileSourceBase {
        EsriSource(String name, String service, int maxZ, String ext) {
            super(name, 0, maxZ, 256, ext,
                    new String[]{"https://server.arcgisonline.com/ArcGIS/rest/services/" + service + "/MapServer/tile/"},
                    "© Esri, Maxar, Earthstar Geographics");
        }

        @Override
        public String getTileURLString(long idx) {
            return getBaseUrl() + MapTileIndex.getZoom(idx) + "/" + MapTileIndex.getY(idx) + "/" + MapTileIndex.getX(idx);
        }
    }

    private static final EsriSource ESRI_IMG = new EsriSource("EsriVeTinh", "World_Imagery", 19, ".jpg");

    private boolean restoring = false;
    private Uri pendingUri = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dens = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("app", MODE_PRIVATE);

        IConfigurationProvider cfg = Configuration.getInstance();
        cfg.load(getApplicationContext(), prefs);
        cfg.setUserAgentValue(getPackageName());
        File base = new File(getFilesDir(), "osmdroid");
        base.mkdirs();
        File tiles = new File(base, "tiles");
        tiles.mkdirs();
        cfg.setOsmdroidBasePath(base);
        cfg.setOsmdroidTileCache(tiles);
        cfg.setTileFileSystemCacheMaxBytes(800L * 1024 * 1024);
        cfg.setTileFileSystemCacheTrimBytes(600L * 1024 * 1024);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFFE8E8E8);
        map = new MapView(this);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT);
        map.setMinZoomLevel(3.0);
        map.setMaxZoomLevel(21.0);
        root.addView(map, new FrameLayout.LayoutParams(-1, -1));

        ptsOverlay = new PointsOverlay(dens);
        ptsOverlay.showLabels = prefs.getBoolean("labels", true);
        ptsOverlay.setListener(new PointsOverlay.Listener() {
            @Override
            public void onTap(PointsOverlay.Item it) {
                ptsOverlay.selected = it.pm;
                map.invalidate();
                showInfo(it.pm, new GeoPoint(it.lat, it.lon));
            }
        });
        map.getOverlays().add(ptsOverlay);
        ScaleBarOverlay scale = new ScaleBarOverlay(map);
        scale.setAlignBottom(true);
        scale.setScaleBarOffset((int) (10 * dens), (int) (40 * dens));
        map.getOverlays().add(scale);

        // Thanh trạng thái phía dưới
        status = new TextView(this);
        status.setTextSize(12);
        status.setTextColor(0xFF202020);
        status.setPadding(dp(8), dp(4), dp(8), dp(4));
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(0xDDFFFFFF);
        sbg.setCornerRadius(dp(6));
        status.setBackground(sbg);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        slp.setMargins(dp(8), 0, dp(8), dp(8));
        root.addView(status, slp);

        // Nút nổi bên phải
        LinearLayout fab = new LinearLayout(this);
        fab.setOrientation(LinearLayout.VERTICAL);
        fab.addView(roundBtn(android.R.drawable.ic_menu_mylocation, "Vị trí của tôi", new View.OnClickListener() {
            public void onClick(View v) { myLocation(); }
        }));
        fab.addView(roundBtn(android.R.drawable.ic_menu_zoom, "Xem toàn bộ", new View.OnClickListener() {
            public void onClick(View v) { zoomAll(); }
        }));
        fab.addView(roundBtn(android.R.drawable.ic_menu_mapmode, "Đổi vệ tinh / bản đồ", new View.OnClickListener() {
            public void onClick(View v) {
                String cur = prefs.getString("base", "sat");
                String nb = (cur.equals("sat") || cur.equals("satonly")) ? "osm" : "sat";
                applyBase(nb);
                toast(nb.equals("sat") ? "Nền: Vệ tinh" : "Nền: Bản đồ đường");
            }
        }));
        fab.addView(roundBtn(android.R.drawable.ic_menu_search, "Tìm kiếm", new View.OnClickListener() {
            public void onClick(View v) { showSearch(); }
        }));
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        flp.setMargins(0, 0, dp(8), 0);
        root.addView(fab, flp);

        setContentView(root);

        // Vị trí bản đồ lần trước
        double lat = Double.longBitsToDouble(prefs.getLong("lat", Double.doubleToLongBits(16.0)));
        double lon = Double.longBitsToDouble(prefs.getLong("lon", Double.doubleToLongBits(106.5)));
        double z = Double.longBitsToDouble(prefs.getLong("zoom", Double.doubleToLongBits(6.0)));
        map.getController().setZoom(z);
        map.getController().setCenter(new GeoPoint(lat, lon));

        if (!prefs.getBoolean("sat_v2", false)) {
            prefs.edit().putBoolean("sat_v2", true).putString("base", "sat").apply();
        }
        applyBase(prefs.getString("base", "sat"));
        updateStatus();
        restore();
        handleIntent(getIntent());
    }

    private ImageButton roundBtn(int icon, String desc, View.OnClickListener l) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setContentDescription(desc);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xF0FFFFFF);
        bg.setStroke(dp(1), 0xFFBDBDBD);
        b.setBackground(bg);
        b.setColorFilter(0xFF1565C0);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(46));
        lp.setMargins(0, dp(5), 0, dp(5));
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(float v) {
        return (int) (v * dens + 0.5f);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    // ================= Menu =================

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, M_OPEN, 0, "Mở file KML/KMZ").setIcon(android.R.drawable.ic_menu_add)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, M_LAYERS, 1, "Lớp hiển thị").setIcon(android.R.drawable.ic_menu_sort_by_size)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, M_BASE, 2, "Bản đồ nền").setIcon(android.R.drawable.ic_menu_mapmode)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, M_SEARCH, 3, "Tìm kiếm / danh sách");
        menu.add(0, M_FIT, 4, "Xem toàn bộ dữ liệu");
        menu.add(0, M_LOC, 5, "Vị trí của tôi");
        menu.add(0, M_LABEL, 6, "Bật/tắt nhãn tên");
        menu.add(0, M_CLEAR, 7, "Xóa dữ liệu trên bản đồ");
        menu.add(0, M_ABOUT, 8, "Giới thiệu");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case M_OPEN: pickFile(REQ_OPEN); return true;
            case M_LAYERS: showLayers(); return true;
            case M_BASE: showBaseMenu(); return true;
            case M_SEARCH: showSearch(); return true;
            case M_FIT: zoomAll(); return true;
            case M_LOC: myLocation(); return true;
            case M_LABEL:
                ptsOverlay.showLabels = !ptsOverlay.showLabels;
                prefs.edit().putBoolean("labels", ptsOverlay.showLabels).apply();
                map.invalidate();
                toast(ptsOverlay.showLabels ? "Đã bật nhãn (hiện khi phóng to)" : "Đã tắt nhãn");
                return true;
            case M_CLEAR: confirmClear(); return true;
            case M_ABOUT:
                new AlertDialog.Builder(this).setTitle("Bản Đồ KML")
                        .setMessage("Mở file KML/KMZ (kết quả đo sóng, file trạm của nhà mạng...) và hiển thị điểm, đường đo, vùng phủ lên bản đồ.\n\n"
                                + "• Bấm vào file .kml/.kmz trong trình quản lý file để mở thẳng bằng app.\n"
                                + "• Chạm vào điểm/đường/vùng để xem thông tin (CGI, LAC, cell...).\n"
                                + "• Bản đồ nền vệ tinh/OSM cần mạng; vùng đã xem được lưu lại để xem khi mất mạng. Có thể nạp file bản đồ offline (.mbtiles/.sqlite/.zip/.gemf).")
                        .setPositiveButton("Đóng", null).show();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void pickFile(int req) {
        Intent i = new Intent(Build.VERSION.SDK_INT >= 19 ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_GET_CONTENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, req);
        } catch (ActivityNotFoundException e) {
            toast("Không có trình chọn file trên máy");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_OPEN) askMode(uri);
        else if (req == REQ_OFFLINE) importOffline(uri);
    }

    // ================= Mở file từ bên ngoài =================

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent it) {
        if (it == null) return;
        Uri u = null;
        if (Intent.ACTION_VIEW.equals(it.getAction())) u = it.getData();
        else if (Intent.ACTION_SEND.equals(it.getAction())) {
            Object o = it.getParcelableExtra(Intent.EXTRA_STREAM);
            if (o instanceof Uri) u = (Uri) o;
        }
        if (u == null) return;
        it.setAction(Intent.ACTION_MAIN);
        it.setData(null);
        if (restoring) pendingUri = u;
        else askMode(u);
    }

    private void askMode(final Uri uri) {
        if (loaded.isEmpty()) {
            importUri(uri, true);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Mở file")
                .setMessage("Bản đồ đang có " + loaded.size() + " file. Chọn cách mở file mới:")
                .setPositiveButton("Thay thế", (d, w) -> importUri(uri, true))
                .setNegativeButton("Thêm chồng lên", (d, w) -> importUri(uri, false))
                .setNeutralButton("Hủy", null).show();
    }

    private AlertDialog progress(String msg) {
        LinearLayout ll = new LinearLayout(this);
        ll.setPadding(dp(24), dp(24), dp(24), dp(24));
        ll.setGravity(Gravity.CENTER_VERTICAL);
        ll.addView(new ProgressBar(this));
        TextView tv = new TextView(this);
        tv.setText(msg);
        tv.setTextSize(16);
        tv.setPadding(dp(16), 0, 0, 0);
        ll.addView(tv);
        AlertDialog d = new AlertDialog.Builder(this).setView(ll).setCancelable(false).create();
        d.show();
        return d;
    }

    private File dataDir() {
        File d = new File(getFilesDir(), "kml");
        d.mkdirs();
        return d;
    }

    private String displayName(Uri uri) {
        String name = null;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) name = c.getString(i);
            }
        } catch (Exception ignored) { }
        if (name == null) name = uri.getLastPathSegment();
        if (name == null) name = "file.kml";
        int sl = name.lastIndexOf('/');
        if (sl >= 0) name = name.substring(sl + 1);
        return name;
    }

    private void importUri(final Uri uri, final boolean replace) {
        final AlertDialog pd = progress("Đang đọc file...");
        new Thread(() -> {
            try {
                String name = displayName(uri);
                byte[] data;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new Exception("Không đọc được file");
                    data = KmlParser.readAll(in);
                }
                final KmlParser.Result res = KmlParser.parse(data, name);
                if (res.placemarks.isEmpty())
                    throw new Exception("Không tìm thấy điểm/đường/vùng nào có tọa độ trong file này");
                File dir = dataDir();
                if (replace) {
                    File[] old = dir.listFiles();
                    if (old != null) for (File f : old) f.delete();
                }
                String safe = name.replaceAll("[\\\\/:*?\"<>|]", "_");
                File f = new File(dir, System.currentTimeMillis() + "_" + safe);
                try (FileOutputStream fo = new FileOutputStream(f)) {
                    fo.write(data);
                }
                final Loaded l = new Loaded();
                l.label = name;
                l.file = f;
                l.res = res;
                runOnUiThread(() -> {
                    pd.dismiss();
                    if (replace) loaded.clear();
                    loaded.add(l);
                    rebuild(true);
                    toast("Đã mở " + name + ": " + res.placemarks.size() + " đối tượng");
                });
            } catch (final Throwable e) {
                runOnUiThread(() -> {
                    pd.dismiss();
                    new AlertDialog.Builder(this).setTitle("Không mở được file")
                            .setMessage(String.valueOf(e instanceof OutOfMemoryError ? "File quá lớn so với bộ nhớ máy" : e.getMessage()))
                            .setPositiveButton("Đóng", null).show();
                });
            }
        }).start();
    }

    private void restore() {
        final File[] files = dataDir().listFiles();
        if (files == null || files.length == 0) return;
        Arrays.sort(files);
        restoring = true;
        final AlertDialog pd = progress("Đang nạp lại dữ liệu lần trước...");
        new Thread(() -> {
            final ArrayList<Loaded> list = new ArrayList<>();
            for (File f : files) {
                try {
                    String n = f.getName();
                    int us = n.indexOf('_');
                    String label = us >= 0 ? n.substring(us + 1) : n;
                    byte[] data;
                    try (InputStream in = new FileInputStream(f)) {
                        data = KmlParser.readAll(in);
                    }
                    Loaded l = new Loaded();
                    l.label = label;
                    l.file = f;
                    l.res = KmlParser.parse(data, label);
                    list.add(l);
                } catch (Throwable ignored) { }
            }
            runOnUiThread(() -> {
                pd.dismiss();
                loaded.clear();
                loaded.addAll(list);
                rebuild(false);
                restoring = false;
                if (pendingUri != null) {
                    Uri u = pendingUri;
                    pendingUri = null;
                    askMode(u);
                }
            });
        }).start();
    }

    private void confirmClear() {
        new AlertDialog.Builder(this).setTitle("Xóa dữ liệu")
                .setMessage("Gỡ toàn bộ file KML đang hiển thị khỏi bản đồ? (File gốc trên máy không bị ảnh hưởng)")
                .setPositiveButton("Xóa", (d, w) -> {
                    File[] old = dataDir().listFiles();
                    if (old != null) for (File f : old) f.delete();
                    loaded.clear();
                    ptsOverlay.selected = null;
                    rebuild(false);
                })
                .setNegativeButton("Hủy", null).show();
    }

    // ================= Dựng bản đồ =================

    private void rebuild(boolean fit) {
        List<Overlay> ovs = map.getOverlays();
        for (Shape s : shapes) ovs.remove(s.ov);
        shapes.clear();

        HashMap<String, Boolean> oldVis = new HashMap<>();
        for (int i = 0; i < folders.size() && i < visible.length; i++) oldVis.put(folders.get(i), visible[i]);
        folders.clear();
        allPms.clear();
        searchIdx.clear();
        HashMap<String, Integer> fIdx = new HashMap<>();
        ArrayList<PointsOverlay.Item> items = new ArrayList<>();
        ArrayList<Integer> cnt = new ArrayList<>();
        ArrayList<Overlay> polyOvs = new ArrayList<>(), lineOvs = new ArrayList<>();
        int nPts = 0, nLines = 0, nPolys = 0;

        for (Loaded l : loaded) {
            for (final KmlParser.Placemark pm : l.res.placemarks) {
                Integer fi = fIdx.get(pm.folder);
                if (fi == null) {
                    fi = folders.size();
                    folders.add(pm.folder);
                    fIdx.put(pm.folder, fi);
                    cnt.add(0);
                }
                cnt.set(fi, cnt.get(fi) + 1);
                pm.folderIdx = fi;
                allPms.add(pm);
                searchIdx.add(buildIdx(pm));

                for (double[] p : pm.points) {
                    items.add(new PointsOverlay.Item(p[0], p[1], pm.pointColor, pm, fi));
                    nPts++;
                }
                for (List<double[]> ln : pm.lines) {
                    if (ln.size() < 2) continue;
                    Polyline pl = new Polyline(map);
                    pl.setPoints(toGeo(ln));
                    pl.getOutlinePaint().setColor(pm.lineColor | 0xFF000000);
                    pl.getOutlinePaint().setStrokeWidth(Math.max(2.5f, pm.lineWidth) * dens * 0.9f);
                    pl.setOnClickListener((poly, mv, pos) -> {
                        showInfo(pm, pos);
                        return true;
                    });
                    lineOvs.add(pl);
                    shapes.add(new Shape(pl, fi));
                    nLines++;
                }
                for (List<double[]> pg : pm.polygons) {
                    if (pg.size() < 3) continue;
                    Polygon poly = new Polygon(map);
                    poly.setPoints(toGeo(pg));
                    poly.getFillPaint().setColor(pm.polyColor);
                    poly.getOutlinePaint().setColor(pm.polyOutline ? (pm.lineColor | 0xFF000000) : 0);
                    poly.getOutlinePaint().setStrokeWidth(Math.max(1.5f, pm.lineWidth * 0.7f) * dens);
                    poly.setOnClickListener((pp, mv, pos) -> {
                        showInfo(pm, pos);
                        return true;
                    });
                    polyOvs.add(poly);
                    shapes.add(new Shape(poly, fi));
                    nPolys++;
                }
            }
        }
        visible = new boolean[folders.size()];
        counts = new int[folders.size()];
        for (int i = 0; i < folders.size(); i++) {
            Boolean o = oldVis.get(folders.get(i));
            visible[i] = o == null || o;
            counts[i] = cnt.get(i);
        }
        int k = Math.min(labelOvs.size(), ovs.size());
        ovs.addAll(k, lineOvs);
        ovs.addAll(k, polyOvs);
        ptsOverlay.setData(items, visible);
        applyVisibility();
        lastCounts = new int[]{nPts, nLines, nPolys};
        updateStatus();
        if (fit) zoomAll();
    }

    private int[] lastCounts = {0, 0, 0};

    private void updateStatus() {
        if (loaded.isEmpty()) {
            status.setText("Chưa có dữ liệu. Bấm + để mở file KML/KMZ");
            return;
        }
        String f = loaded.size() == 1 ? loaded.get(0).label : loaded.size() + " file";
        StringBuilder sb = new StringBuilder(f).append("\n").append(lastCounts[0]).append(" điểm");
        if (lastCounts[1] > 0) sb.append(" · ").append(lastCounts[1]).append(" đường");
        if (lastCounts[2] > 0) sb.append(" · ").append(lastCounts[2]).append(" vùng");
        int hidden = 0;
        for (boolean b : visible) if (!b) hidden++;
        if (hidden > 0) sb.append(" · ẩn ").append(hidden).append(" lớp");
        status.setText(sb);
    }

    private static ArrayList<GeoPoint> toGeo(List<double[]> pts) {
        ArrayList<GeoPoint> g = new ArrayList<>(pts.size());
        for (double[] p : pts) g.add(new GeoPoint(p[0], p[1]));
        return g;
    }

    private void applyVisibility() {
        for (Shape s : shapes) s.ov.setEnabled(s.folder < visible.length && visible[s.folder]);
        updateStatus();
        map.invalidate();
    }

    private void zoomAll() {
        double n = -90, s = 90, e = -180, w = 180;
        int c = 0;
        for (KmlParser.Placemark pm : allPms) {
            if (pm.folderIdx < visible.length && !visible[pm.folderIdx]) continue;
            ArrayList<double[]> all = new ArrayList<>(pm.points);
            for (List<double[]> l : pm.lines) all.addAll(l);
            for (List<double[]> l : pm.polygons) all.addAll(l);
            for (double[] p : all) {
                n = Math.max(n, p[0]);
                s = Math.min(s, p[0]);
                e = Math.max(e, p[1]);
                w = Math.min(w, p[1]);
                c++;
            }
        }
        if (c == 0) {
            if (!loaded.isEmpty()) toast("Không có lớp nào đang hiển thị");
            return;
        }
        if (n - s < 0.004) { n += 0.002; s -= 0.002; }
        if (e - w < 0.004) { e += 0.002; w -= 0.002; }
        final BoundingBox bb = new BoundingBox(Math.min(n, 85), e, Math.max(s, -85), w);
        if (map.getWidth() == 0 || map.getHeight() == 0) {
            map.addOnFirstLayoutListener((v, l, t, r, b) -> doZoom(bb));
        } else doZoom(bb);
    }

    private void doZoom(BoundingBox bb) {
        try {
            map.zoomToBoundingBox(bb, false, dp(40));
        } catch (Exception ex) {
            map.getController().setCenter(new GeoPoint((bb.getLatNorth() + bb.getLatSouth()) / 2, (bb.getLonEast() + bb.getLonWest()) / 2));
        }
    }

    // ================= Thông tin đối tượng =================

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static GeoPoint repPoint(KmlParser.Placemark pm) {
        if (!pm.points.isEmpty()) return new GeoPoint(pm.points.get(0)[0], pm.points.get(0)[1]);
        List<double[]> l = !pm.lines.isEmpty() ? pm.lines.get(0) : (!pm.polygons.isEmpty() ? pm.polygons.get(0) : null);
        if (l == null || l.isEmpty()) return null;
        if (!pm.lines.isEmpty()) {
            double[] m = l.get(l.size() / 2);
            return new GeoPoint(m[0], m[1]);
        }
        double la = 0, lo = 0;
        for (double[] p : l) { la += p[0]; lo += p[1]; }
        return new GeoPoint(la / l.size(), lo / l.size());
    }

    private static double dist(double la1, double lo1, double la2, double lo2) {
        double R = 6371000, dLa = Math.toRadians(la2 - la1), dLo = Math.toRadians(lo2 - lo1);
        double a = Math.sin(dLa / 2) * Math.sin(dLa / 2) + Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2)) * Math.sin(dLo / 2) * Math.sin(dLo / 2);
        return 2 * R * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    private void showInfo(final KmlParser.Placemark pm, GeoPoint at) {
        GeoPoint gp0 = !pm.points.isEmpty() ? repPoint(pm) : (at != null ? at : repPoint(pm));
        final GeoPoint gp = gp0 != null ? gp0 : new GeoPoint(0.0, 0.0);
        final String coord = String.format(Locale.US, "%.6f, %.6f", gp.getLatitude(), gp.getLongitude());

        StringBuilder h = new StringBuilder("<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>body{font-family:sans-serif;font-size:14px;margin:6px;color:#222;word-wrap:break-word}"
                + "table{border-collapse:collapse;width:100%;margin-bottom:8px}td{border:1px solid #ccc;padding:4px 6px;vertical-align:top}"
                + "td.k{background:#eef3fb;font-weight:bold;width:38%}.m{color:#666;font-size:12px}img{max-width:100%}</style></head><body>");
        h.append("<div class='m'>").append(esc(pm.folder)).append("</div>");
        h.append("<table>");
        h.append("<tr><td class='k'>Tọa độ</td><td>").append(coord).append("</td></tr>");
        if (!pm.lines.isEmpty()) {
            double len = 0;
            int np = 0;
            for (List<double[]> l : pm.lines) {
                np += l.size();
                for (int i = 1; i < l.size(); i++) len += dist(l.get(i - 1)[0], l.get(i - 1)[1], l.get(i)[0], l.get(i)[1]);
            }
            h.append("<tr><td class='k'>Chiều dài</td><td>").append(len >= 1000 ? String.format(Locale.US, "%.2f km", len / 1000) : String.format(Locale.US, "%.0f m", len))
                    .append(" (").append(np).append(" điểm)</td></tr>");
        }
        for (Map.Entry<String, String> en : pm.data.entrySet()) {
            h.append("<tr><td class='k'>").append(esc(en.getKey())).append("</td><td>").append(esc(en.getValue())).append("</td></tr>");
        }
        h.append("</table>");
        String desc = pm.description;
        if (desc != null && !desc.isEmpty()) {
            if (desc.contains("<")) h.append(desc);
            else h.append(esc(desc).replace("\n", "<br>"));
        }
        h.append("</body></html>");

        WebView wv = new WebView(this);
        wv.getSettings().setJavaScriptEnabled(false);
        wv.loadDataWithBaseURL(null, h.toString(), "text/html", "utf-8", null);
        wv.setLayoutParams(new ViewGroup.LayoutParams(-1, -2));

        new AlertDialog.Builder(this)
                .setTitle(pm.name.isEmpty() ? "(không tên)" : pm.name)
                .setView(wv)
                .setPositiveButton("Chỉ đường", (d, w) -> navigate(gp, pm.name))
                .setNeutralButton("Chép tọa độ", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("toa do", coord));
                    toast("Đã chép: " + coord);
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void navigate(GeoPoint g, String name) {
        String ll = g.getLatitude() + "," + g.getLongitude();
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + ll));
            i.setPackage("com.google.android.apps.maps");
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + ll + "?q=" + ll + "(" + Uri.encode(name) + ")")));
            } catch (Exception e2) {
                toast("Không có app bản đồ để chỉ đường");
            }
        }
    }

    // ================= Tìm kiếm =================

    static String norm(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT);
    }

    private static String buildIdx(KmlParser.Placemark pm) {
        StringBuilder sb = new StringBuilder(pm.name).append(' ');
        for (Map.Entry<String, String> e : pm.data.entrySet()) sb.append(e.getValue()).append(' ');
        if (pm.description != null && !pm.description.isEmpty()) {
            String d = pm.description.replaceAll("<[^>]*>", " ").replace("&nbsp;", " ");
            sb.append(d.length() > 1000 ? d.substring(0, 1000) : d);
        }
        return norm(sb.toString());
    }

    private void showSearch() {
        if (allPms.isEmpty()) {
            toast("Chưa có dữ liệu. Hãy mở file KML trước");
            return;
        }
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(12), dp(4), dp(12), 0);
        final EditText et = new EditText(this);
        et.setHint("Tên trạm, CGI, LAC, cell...");
        et.setSingleLine(true);
        ll.addView(et);
        final TextView info = new TextView(this);
        info.setTextSize(12);
        ll.addView(info);
        ListView lv = new ListView(this);
        ll.addView(lv, new LinearLayout.LayoutParams(-1, dp(380)));
        final ArrayList<KmlParser.Placemark> res = new ArrayList<>();
        final ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<String>());
        lv.setAdapter(ad);
        final AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Tìm kiếm (" + allPms.size() + " đối tượng)")
                .setView(ll).setNegativeButton("Đóng", null).create();
        et.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { doFilter(s.toString(), res, ad, info); }
        });
        lv.setOnItemClickListener((p, v, pos, id) -> {
            dlg.dismiss();
            goTo(res.get(pos));
        });
        doFilter("", res, ad, info);
        dlg.show();
    }

    private void doFilter(String q, ArrayList<KmlParser.Placemark> res, ArrayAdapter<String> ad, TextView info) {
        res.clear();
        ArrayList<String> labels = new ArrayList<>();
        String nq = norm(q.trim());
        String[] parts = nq.isEmpty() ? new String[0] : nq.split("\\s+");
        int total = 0;
        for (int i = 0; i < allPms.size(); i++) {
            String idx = searchIdx.get(i);
            boolean ok = true;
            for (String p : parts) if (!idx.contains(p)) { ok = false; break; }
            if (!ok) continue;
            total++;
            if (res.size() < 500) {
                KmlParser.Placemark pm = allPms.get(i);
                res.add(pm);
                labels.add((pm.name.isEmpty() ? "(không tên)" : pm.name) + "\n" + pm.folder);
            }
        }
        ad.clear();
        ad.addAll(labels);
        ad.notifyDataSetChanged();
        info.setText(total > 500 ? "Tìm thấy " + total + " (hiện 500 đầu tiên)" : "Tìm thấy " + total);
    }

    private void goTo(KmlParser.Placemark pm) {
        if (pm.folderIdx < visible.length && !visible[pm.folderIdx]) {
            visible[pm.folderIdx] = true;
            applyVisibility();
        }
        GeoPoint g = repPoint(pm);
        if (g == null) return;
        ptsOverlay.selected = pm;
        map.getController().setZoom(Math.max(map.getZoomLevelDouble(), 16.0));
        map.getController().setCenter(g);
        map.invalidate();
        showInfo(pm, g);
    }

    // ================= Lớp hiển thị =================

    private void showLayers() {
        if (folders.isEmpty()) {
            toast("Chưa có dữ liệu");
            return;
        }
        String[] names = new String[folders.size()];
        for (int i = 0; i < names.length; i++) names[i] = folders.get(i) + "  (" + counts[i] + ")";
        final boolean[] tmp = visible.clone();
        new AlertDialog.Builder(this).setTitle("Lớp hiển thị")
                .setMultiChoiceItems(names, tmp, (d, w, c) -> tmp[w] = c)
                .setPositiveButton("Áp dụng", (d, w) -> {
                    System.arraycopy(tmp, 0, visible, 0, visible.length);
                    applyVisibility();
                })
                .setNeutralButton("Bật/Tắt hết", (d, w) -> {
                    boolean all = true;
                    for (boolean b : visible) if (!b) { all = false; break; }
                    Arrays.fill(visible, !all);
                    applyVisibility();
                    showLayers();
                })
                .setNegativeButton("Hủy", null).show();
    }

    // ================= Bản đồ nền =================

    private void showBaseMenu() {
        String cur = prefs.getString("base", "sat");
        final String[] keys = {"sat", "satonly", "osm", "topo", "offline", "none"};
        String[] names = {"Vệ tinh + tên đường, địa danh (cần mạng)", "Vệ tinh (chỉ ảnh, cần mạng)",
                "Bản đồ đường OpenStreetMap (cần mạng)", "Bản đồ địa hình OpenTopoMap (cần mạng)",
                "Bản đồ offline từ file (.mbtiles/.sqlite/.zip/.gemf)", "Không dùng nền (chỉ hiện dữ liệu)"};
        int sel = Arrays.asList(keys).indexOf(cur);
        new AlertDialog.Builder(this).setTitle("Bản đồ nền")
                .setSingleChoiceItems(names, sel, (d, w) -> {
                    d.dismiss();
                    if (keys[w].equals("offline")) {
                        File f = new File(prefs.getString("offlineFile", ""));
                        if (f.exists()) {
                            new AlertDialog.Builder(this).setTitle("Bản đồ offline")
                                    .setMessage("Đang có: " + f.getName())
                                    .setPositiveButton("Dùng file này", (d2, w2) -> applyBase("offline"))
                                    .setNegativeButton("Chọn file khác", (d2, w2) -> pickFile(REQ_OFFLINE))
                                    .show();
                        } else pickFile(REQ_OFFLINE);
                    } else applyBase(keys[w]);
                }).show();
    }

    private void applyBase(String b) {
        if ("offline".equals(b)) {
            File f = new File(prefs.getString("offlineFile", ""));
            if (f.exists() && setOffline(f)) {
                prefs.edit().putString("base", "offline").apply();
                return;
            }
            b = "osm";
        }
        prefs.edit().putString("base", b).apply();
        if (!(map.getTileProvider() instanceof MapTileProviderBasic)) {
            map.setTileProvider(new MapTileProviderBasic(getApplicationContext()));
        }
        boolean sat = "sat".equals(b) || "satonly".equals(b);
        map.setTileSource(sat ? ESRI_IMG : ("topo".equals(b) ? TileSourceFactory.OpenTopo : TileSourceFactory.MAPNIK));
        setLabels("sat".equals(b));
        map.getOverlayManager().getTilesOverlay().setEnabled(!"none".equals(b));
        map.invalidate();
    }

    /** Lớp tên đường + địa danh phủ lên ảnh vệ tinh. */
    private void setLabels(boolean on) {
        for (TilesOverlay t : labelOvs) {
            map.getOverlays().remove(t);
            t.onDetach(map);
        }
        labelOvs.clear();
        if (!on) return;
        String[] svcs = {"Reference/World_Transportation", "Reference/World_Boundaries_and_Places"};
        for (int i = 0; i < svcs.length; i++) {
            MapTileProviderBasic p = new MapTileProviderBasic(getApplicationContext(),
                    new EsriSource("EsriNhan" + i, svcs[i], 19, ".png"));
            p.getTileRequestCompleteHandlers().add(map.getTileRequestCompleteHandler());
            TilesOverlay t = new TilesOverlay(p, getApplicationContext());
            t.setLoadingBackgroundColor(Color.TRANSPARENT);
            t.setLoadingLineColor(Color.TRANSPARENT);
            map.getOverlays().add(i, t);
            labelOvs.add(t);
        }
        map.invalidate();
    }

    private boolean setOffline(File f) {
        try {
            OfflineTileProvider prov = new OfflineTileProvider(new SimpleRegisterReceiver(getApplicationContext()), new File[]{f});
            setLabels(false);
            map.setTileProvider(prov);
            String src = null;
            IArchiveFile[] arcs = prov.getArchives();
            if (arcs != null && arcs.length > 0) {
                Set<String> s = arcs[0].getTileSources();
                if (s != null && !s.isEmpty()) src = s.iterator().next();
            }
            if (src != null && !src.isEmpty()) map.setTileSource(FileBasedTileSource.getSource(src));
            else map.setTileSource(TileSourceFactory.DEFAULT_TILE_SOURCE);
            map.getOverlayManager().getTilesOverlay().setEnabled(true);
            map.invalidate();
            return true;
        } catch (Throwable e) {
            toast("Không mở được bản đồ offline: " + e.getMessage());
            return false;
        }
    }

    private void importOffline(final Uri uri) {
        final String name = displayName(uri);
        String low = name.toLowerCase(Locale.ROOT);
        if (!(low.endsWith(".mbtiles") || low.endsWith(".sqlite") || low.endsWith(".zip") || low.endsWith(".gemf"))) {
            toast("Chỉ hỗ trợ file bản đồ .mbtiles, .sqlite, .zip, .gemf");
            return;
        }
        final AlertDialog pd = progress("Đang chép bản đồ offline...");
        new Thread(() -> {
            try {
                File dir = new File(getFilesDir(), "offlinemap");
                dir.mkdirs();
                File[] old = dir.listFiles();
                if (old != null) for (File f : old) f.delete();
                File out = new File(dir, name.replaceAll("[\\\\/:*?\"<>|]", "_"));
                try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream fo = new FileOutputStream(out)) {
                    if (in == null) throw new Exception("Không đọc được file");
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
                }
                prefs.edit().putString("offlineFile", out.getAbsolutePath()).apply();
                runOnUiThread(() -> {
                    pd.dismiss();
                    applyBase("offline");
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    pd.dismiss();
                    toast("Lỗi chép bản đồ: " + e.getMessage());
                });
            }
        }).start();
    }

    // ================= Vị trí =================

    private void myLocation() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
            return;
        }
        startLoc();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_LOC) {
            boolean ok = false;
            for (int r : res) if (r == PackageManager.PERMISSION_GRANTED) ok = true;
            if (ok) startLoc();
            else toast("Cần cấp quyền vị trí để hiện vị trí của bạn");
        }
    }

    private void startLoc() {
        if (myLoc == null) {
            myLoc = new MyLocationNewOverlay(new GpsMyLocationProvider(getApplicationContext()), map);
            map.getOverlays().add(myLoc);
        }
        myLoc.enableMyLocation();
        locOn = true;
        GeoPoint g = myLoc.getMyLocation();
        if (g != null) {
            map.getController().setZoom(Math.max(map.getZoomLevelDouble(), 15.0));
            map.getController().animateTo(g);
        } else {
            toast("Đang lấy vị trí GPS...");
            myLoc.runOnFirstFix(() -> runOnUiThread(() -> {
                GeoPoint p = myLoc.getMyLocation();
                if (p != null) {
                    map.getController().setZoom(Math.max(map.getZoomLevelDouble(), 15.0));
                    map.getController().animateTo(p);
                }
            }));
        }
    }

    // ================= Vòng đời =================

    @Override
    protected void onResume() {
        super.onResume();
        map.onResume();
        if (locOn && myLoc != null) myLoc.enableMyLocation();
    }

    @Override
    protected void onPause() {
        super.onPause();
        map.onPause();
        if (myLoc != null) myLoc.disableMyLocation();
        org.osmdroid.api.IGeoPoint c = map.getMapCenter();
        prefs.edit()
                .putLong("lat", Double.doubleToLongBits(c.getLatitude()))
                .putLong("lon", Double.doubleToLongBits(c.getLongitude()))
                .putLong("zoom", Double.doubleToLongBits(map.getZoomLevelDouble()))
                .apply();
    }
}
