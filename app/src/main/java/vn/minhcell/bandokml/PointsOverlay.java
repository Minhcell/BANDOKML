package vn.minhcell.bandokml;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.view.MotionEvent;

import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

import java.util.ArrayList;
import java.util.List;

/** Vẽ nhanh rất nhiều điểm (hàng chục nghìn trạm) dạng chấm màu + nhãn khi phóng to. */
public class PointsOverlay extends Overlay {

    public static class Item {
        public final double lat, lon;
        public final int color;
        public final KmlParser.Placemark pm;
        public final int folder;

        public Item(double lat, double lon, int color, KmlParser.Placemark pm, int folder) {
            this.lat = lat;
            this.lon = lon;
            this.color = color;
            this.pm = pm;
            this.folder = folder;
        }
    }

    public interface Listener {
        void onTap(Item it);
    }

    private List<Item> items = new ArrayList<>();
    private boolean[] visible = new boolean[0];
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private final GeoPoint gp = new GeoPoint(0.0, 0.0);
    private final Point pt = new Point();
    private Listener listener;
    public KmlParser.Placemark selected;
    public boolean showLabels = true;

    public PointsOverlay(float density) {
        d = density;
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setColor(0xFFFFFFFF);
        stroke.setStrokeWidth(1.5f * d);
        text.setColor(0xFF202020);
        text.setTextSize(12 * d);
        text.setFakeBoldText(true);
        halo.setColor(0xFFFFFFFF);
        halo.setTextSize(12 * d);
        halo.setFakeBoldText(true);
        halo.setStyle(Paint.Style.STROKE);
        halo.setStrokeWidth(3 * d);
        sel.setStyle(Paint.Style.STROKE);
        sel.setColor(0xFFFF1744);
        sel.setStrokeWidth(3 * d);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setData(List<Item> items, boolean[] visible) {
        this.items = items;
        this.visible = visible;
    }

    private boolean vis(Item it) {
        return it.folder < visible.length && visible[it.folder];
    }

    @Override
    public void draw(Canvas c, MapView mv, boolean shadow) {
        if (shadow || items.isEmpty()) return;
        Projection pj = mv.getProjection();
        BoundingBox bb = pj.getBoundingBox();
        double mLat = (bb.getLatNorth() - bb.getLatSouth()) * 0.05;
        double n = bb.getLatNorth() + mLat, s = bb.getLatSouth() - mLat;
        double e = bb.getLonEast(), w = bb.getLonWest();
        boolean wrap = w > e;
        double zoom = mv.getZoomLevelDouble();
        float r = zoom >= 15 ? 7 * d : zoom >= 12 ? 5.5f * d : zoom >= 9 ? 4 * d : 3 * d;
        boolean labels = showLabels && zoom >= 14;
        int labelCount = 0;
        float selX = Float.NaN, selY = 0;

        for (int i = 0, sz = items.size(); i < sz; i++) {
            Item it = items.get(i);
            if (!vis(it)) continue;
            if (it.lat < s || it.lat > n) continue;
            if (!wrap) { if (it.lon < w || it.lon > e) continue; }
            else if (it.lon < w && it.lon > e) continue;
            gp.setCoords(it.lat, it.lon);
            pj.toPixels(gp, pt);
            fill.setColor(it.color);
            c.drawCircle(pt.x, pt.y, r, fill);
            c.drawCircle(pt.x, pt.y, r, stroke);
            if (it.pm == selected) { selX = pt.x; selY = pt.y; }
            if (labels && labelCount < 400 && it.pm.name.length() > 0) {
                String lb = it.pm.name.length() > 30 ? it.pm.name.substring(0, 30) + "…" : it.pm.name;
                c.drawText(lb, pt.x + r + 3 * d, pt.y + 4 * d, halo);
                c.drawText(lb, pt.x + r + 3 * d, pt.y + 4 * d, text);
                labelCount++;
            }
        }
        if (!Float.isNaN(selX)) c.drawCircle(selX, selY, r + 6 * d, sel);
    }

    @Override
    public boolean onSingleTapConfirmed(MotionEvent ev, MapView mv) {
        if (listener == null || items.isEmpty()) return false;
        Projection pj = mv.getProjection();
        BoundingBox bb = pj.getBoundingBox();
        float best = (24 * d) * (24 * d);
        Item hit = null;
        float x = ev.getX(), y = ev.getY();
        for (int i = 0, sz = items.size(); i < sz; i++) {
            Item it = items.get(i);
            if (!vis(it)) continue;
            if (it.lat < bb.getLatSouth() || it.lat > bb.getLatNorth()) continue;
            gp.setCoords(it.lat, it.lon);
            pj.toPixels(gp, pt);
            float dx = pt.x - x, dy = pt.y - y;
            float dd = dx * dx + dy * dy;
            if (dd < best) { best = dd; hit = it; }
        }
        if (hit != null) {
            listener.onTap(hit);
            return true;
        }
        return false;
    }
}
