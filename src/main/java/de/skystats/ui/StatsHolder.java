package de.skystats.ui;

import de.skystats.model.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import java.util.*;

public final class StatsHolder implements InventoryHolder {
    public record ReturnPoint(Route route, Context context) {}
    public record Context(Snapshot snapshot, PlayerStats target, ReturnPoint returnTo, StatComparison comparison,
                          AdvancementSnapshot advSnapshot, PlayerAdvancements advTarget) {
        public Context(Snapshot snapshot, PlayerStats target) { this(snapshot, target, null, null, null, null); }
        public Context(Snapshot snapshot, PlayerStats target, ReturnPoint returnTo, StatComparison comparison) {
            this(snapshot, target, returnTo, comparison, null, null);
        }
        public Context withSnapshot(Snapshot value) { return new Context(value, target, returnTo, null, advSnapshot, advTarget); }
        public Context withTarget(PlayerStats value) { return new Context(snapshot, value, returnTo, null, advSnapshot, advTarget); }
        public Context withComparison(StatComparison value) { return new Context(snapshot, target, returnTo, value, advSnapshot, advTarget); }
        public Context withAdvSnapshot(AdvancementSnapshot value) { return new Context(snapshot, target, returnTo, comparison, value, advTarget); }
        public Context withAdvTarget(PlayerAdvancements value) { return new Context(snapshot, target, returnTo, comparison, advSnapshot, value); }
        public Context withReturnTo(ReturnPoint value) { return new Context(snapshot, target, value, comparison, advSnapshot, advTarget); }
        public UUID targetUuid() {
            if (target != null) return target.uuid();
            if (advTarget != null) return advTarget.uuid();
            return null;
        }
        public String targetName() {
            if (target != null) return target.name();
            if (advTarget != null) return advTarget.name();
            return "Unknown";
        }
    }
    private final UUID viewer;
    private final Route route;
    private final Context context;
    private final List<?> rows;
    private final Map<Integer, Runnable> actions = new HashMap<>();
    private Inventory inventory;
    public StatsHolder(UUID viewer, Route route, Context context, List<?> rows) {
        this.viewer = viewer; this.route = route; this.context = context; this.rows = rows;
    }
    @Override public Inventory getInventory() { return Objects.requireNonNull(inventory, "Inventory is not attached yet"); }
    public void attach(Inventory inventory) { if (this.inventory != null) throw new IllegalStateException("Inventory already attached"); this.inventory = inventory; }
    public UUID viewer() { return viewer; }
    public Route route() { return route; }
    public Context context() { return context; }
    public List<?> rows() { return rows; }
    public void action(int slot, Runnable action) { actions.put(slot, action); }
    public Runnable action(int slot) { return actions.get(slot); }
}
