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
import java.util.concurrent.ConcurrentHashMap;

/** Frame coordinates are relative to the unflipped layer origin. A disabled switch has no current template. */
public record MapTrap(int x, int y, Template template, boolean flipped, int flowX, int flowY,
                      States states, long changedAt) {
    private static final Map<String, Map<String, Template>> OBJECT_SETS = new ConcurrentHashMap<>();

    public MapTrap(int x, int y, Template template) {
        this(x, y, template, false, 0, 0, null, 0);
    }

    public record States(String name, Template idle, Template active) {}

    public record Bounds(int left, int top, int right, int bottom) {}

    /** endMs is exclusive. Inactive frames have no hitbox. Direction uses WZ clock positions. */
    public record Frame(int endMs, Bounds hitbox, int direction) {
        public Frame(int endMs, Bounds hitbox) {
            this(endMs, hitbox, 0);
        }
    }

    public record Template(int damage, int forceHp, int moveW, int moveH, int periodMs, int phaseMs,
                           int repeatFrom, List<Frame> frames, Bounds bounds) {
        public Template(int damage, int moveW, List<Frame> frames, Bounds bounds) {
            this(damage, -1, moveW, 0, 5000, 0, 0, frames, bounds);
        }

        public Template {
            frames = List.copyOf(frames);
        }
    }

    /** FIELD_OBSTACLE_ONOFF changes one named layer; other layers keep their clocks. */
    static List<MapTrap> changeState(List<MapTrap> traps, String name, int state) {
        // v83: 0 resets a layer, 1 activates it, and the flame's s2 extinguishes it.
        if (state < 0 || state > 2) return traps;
        for (int i = 0; i < traps.size(); i++) {
            MapTrap trap = traps.get(i);
            States states = trap.states;
            if (states == null || !states.name.equals(name)) continue;
            Template next = state == 1 ? states.active : states.idle;
            List<MapTrap> updated = new ArrayList<>(traps);
            updated.set(i, new MapTrap(trap.x, trap.y, next, trap.flipped, trap.flowX, trap.flowY,
                    states, System.currentTimeMillis()));
            return List.copyOf(updated);
        }
        return traps;
    }

    /** Use the already resolved map image, including info/link targets. Never retain its WZ tree. */
    public static List<MapTrap> fromMapData(Data mapData) {
        List<MapTrap> traps = new ArrayList<>();
        for (Data layer : mapData) {
            Data objects = layer.getChildByPath("obj");
            if (objects == null) continue;
            for (Data object : objects) {
                String set = DataTool.getString("oS", object, "");
                if (set.isEmpty()) continue;
                Map<String, Template> templates = OBJECT_SETS.computeIfAbsent(set, MapTrap::loadObjectSet);
                if (templates.isEmpty()) continue;
                String path = DataTool.getString("l0", object) + "/" + DataTool.getString("l1", object)
                        + "/" + DataTool.getString("l2", object);
                Template template = templates.get(path);
                String name = DataTool.getString("name", object, "");
                Template active = name.isEmpty() ? null : templates.get(path + "/s1");
                if (template != null || active != null) {
                    int flow = DataTool.getInt("flow", object, 0);
                    traps.add(new MapTrap(DataTool.getInt("x", object), DataTool.getInt("y", object), template,
                            DataTool.getInt("f", object, 0) != 0,
                            (flow & 1) != 0 ? DataTool.getInt("rx", object, 0) : 0,
                            (flow & 2) != 0 ? DataTool.getInt("ry", object, 0) : 0,
                            active == null ? null : new States(name, template, active), 0));
                }
            }
        }
        return List.copyOf(traps);
    }

    private static Map<String, Template> loadObjectSet(String set) {
        Data root = DataProviderFactory.getDataProvider(WZFiles.MAP).getData("Obj/" + set + ".img");
        if (root == null) return Map.of();
        Map<String, Template> result = new HashMap<>();
        for (Data group : root) {
            for (Data type : group) {
                for (Data object : type) {
                    Template template = readTemplate(object);
                    Data state = object.getChildByPath("s1");
                    if (template == null && state == null) continue;
                    String path = group.getName() + "/" + type.getName() + "/" + object.getName();
                    if (template != null) result.put(path, template);
                    if (state != null) {
                        Template active = readTemplate(state);
                        if (active != null) result.put(path + "/s1", active);
                    }
                }
            }
        }
        return Map.copyOf(result);
    }

    private static Template readTemplate(Data object) {
        if (DataTool.getInt("obstacle", object, 0) == 0) return null;
        // MakeObstacles defaults missing damage to 10. Explicit zero is a field transfer.
        int damage = DataTool.getInt("damage", object, 10);
        if (damage <= 0) return null;
        int direction = DataTool.getInt("dir", object, 0);
        int width = 0, height = 0, period = 0, phase = 0, duration = 0;
        List<Frame> frames = new ArrayList<>();
        Bounds bounds = null;
        for (int i = 0; ; i++) {
            Data frame = object.getChildByPath(Integer.toString(i));
            if (frame == null) break;
            if (frame.getType() == DataType.UOL) frame = object.getChildByPath((String) frame.getData());
            if (frame == null) return null;
            if (i == 0) {
                int motion = DataTool.getInt("moveType", frame, 0);
                if (motion == 1 || motion == 3) width = DataTool.getInt("moveW", frame, 100);
                if (motion == 2 || motion == 3) height = DataTool.getInt("moveH", frame, 100);
                period = DataTool.getInt("moveP", frame, 5000);
                if (period < 4) return null;
                // MakeElipticalMove starts the rotating vector at (0,-W) or (-H,0).
                if (DataTool.getInt("centerStart", frame, 0) != 0) {
                    phase = width != 0 ? period * 3 / 4 : period / 4;
                }
            }
            duration += Math.max(1, DataTool.getInt("delay", frame, 120));
            Point lt = DataTool.getPoint("lt", frame, null);
            Point rb = DataTool.getPoint("rb", frame, null);
            Bounds hitbox = null;
            if (lt != null && rb != null && (rb.x - lt.x >= 5 || rb.y - lt.y >= 5)) {
                hitbox = new Bounds(lt.x, lt.y, rb.x, rb.y);
                bounds = bounds == null ? hitbox : new Bounds(Math.min(bounds.left, lt.x),
                        Math.min(bounds.top, lt.y), Math.max(bounds.right, rb.x), Math.max(bounds.bottom, rb.y));
            }
            frames.add(new Frame(duration, hitbox, direction != 0 ? direction : DataTool.getInt("dir", frame, 0)));
        }
        if (bounds == null) return null;
        // The alternating javelin sprites share the moving body defined by the first canvas.
        if ((width != 0 || height != 0) && frames.size() == 2 && frames.getLast().hitbox == null) {
            frames.removeLast();
        }
        int repeat = DataTool.getInt("repeat", object, 0);
        return new Template(damage, DataTool.getInt("forceHP", object, -1), width, height, period, phase,
                repeat < 0 || repeat >= frames.size() ? -1 : repeat, frames, bounds);
    }
}
