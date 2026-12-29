package org.gms.server.maps;

import org.gms.provider.Data;
import org.gms.provider.DataProviderFactory;
import org.gms.provider.DataTool;
import org.gms.provider.wz.DataType;
import org.gms.provider.wz.WZFiles;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A moving obstacle placed in a map layer. Coordinates in the shared template are relative to (x, y). */
public record MapTrap(int x, int y, Template template) {
    public record Bounds(int left, int top, int right, int bottom) {}

    /** endMs is exclusive. A retracted spike has no hitbox. */
    public record Frame(int endMs, Bounds hitbox) {}

    public record Template(int damage, int moveW, List<Frame> frames, Bounds bounds) {
        public Template {
            frames = List.copyOf(frames);
        }
    }

    /** Use the already resolved map image, including info/link targets. Never retain its WZ tree. */
    public static List<MapTrap> fromMapData(Data mapData) {
        List<MapTrap> traps = new ArrayList<>();
        for (Data layer : mapData) {
            Data objects = layer.getChildByPath("obj");
            if (objects == null) continue;
            for (Data object : objects) {
                if (!"trap".equals(DataTool.getString("oS", object, ""))
                        || !"moving".equals(DataTool.getString("l0", object, ""))) continue;
                String path = DataTool.getString("l1", object) + "/" + DataTool.getString("l2", object);
                Template template = Templates.BY_PATH.get(path);
                if (template != null) {
                    traps.add(new MapTrap(DataTool.getInt("x", object), DataTool.getInt("y", object), template));
                }
            }
        }
        return List.copyOf(traps);
    }

    private static class Templates {
        static final Map<String, Template> BY_PATH = load();

        private static Map<String, Template> load() {
            Data root = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Obj/trap.img");
            if (root == null) return Map.of();
            Map<String, Template> result = new HashMap<>();
            for (String path : List.of("artificiality/3", "artificiality/4", "artificiality/5", "javelin/1", "javelin/2")) {
                Data object = root.getChildByPath("moving/" + path);
                if (object == null || DataTool.getInt("obstacle", object, 0) == 0) continue;
                int moveW = DataTool.getInt("0/moveW", object, 0);
                int duration = 0;
                List<Frame> frames = new ArrayList<>();
                Bounds bounds = null;
                for (int i = 0; ; i++) {
                    Data frame = object.getChildByPath(Integer.toString(i));
                    if (frame == null) break;
                    if (frame.getType() == DataType.UOL) frame = object.getChildByPath((String) frame.getData());
                    duration += DataTool.getInt("delay", frame);
                    Point lt = DataTool.getPoint("lt", frame, null);
                    Point rb = DataTool.getPoint("rb", frame, null);
                    Bounds hitbox = null;
                    if (lt != null && rb != null) {
                        hitbox = new Bounds(lt.x, lt.y, rb.x, rb.y);
                        bounds = bounds == null ? hitbox : new Bounds(Math.min(bounds.left, lt.x),
                                Math.min(bounds.top, lt.y), Math.max(bounds.right, rb.x), Math.max(bounds.bottom, rb.y));
                    }
                    frames.add(new Frame(duration, hitbox));
                    // The javelin's second sprite reuses the same moving body.
                    if (moveW != 0) break;
                }
                if (bounds != null) {
                    result.put(path, new Template(DataTool.getInt("damage", object), moveW, frames, bounds));
                }
            }
            return result;
        }
    }
}
