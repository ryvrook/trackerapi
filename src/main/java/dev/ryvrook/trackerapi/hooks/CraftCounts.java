package dev.ryvrook.trackerapi.hooks;

import com.hypixel.hytale.builtin.crafting.component.CraftingManager;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.Queue;
import java.util.WeakHashMap;

/**
 * How many recipe runs one {@code CraftRecipeEvent.Post} stands for.
 *
 * <p>Since server 0.8.0 every event carries the quantity of the whole job, however much of it just finished.
 * A queued job fires an event each time some of its units finish, after the engine has moved the job's
 * {@code quantityCompleted} forward. A timed recipe finishes one unit per event, an untimed batch finishes all
 * of it in one event or, when the batch cannot take its inputs at once, one unit per tick. So for a queued job
 * the run count is how far {@code quantityCompleted} moved since the last event of that job. The job is still
 * at the head of the player's queue while the event runs. An instant craft has no job, and its one event
 * carries the real quantity. When the job cannot be read the count falls back to one run for a timed recipe
 * and the quantity otherwise.
 */
public final class CraftCounts {
    private static final Map<Object, long[]> SEEN = new WeakHashMap<>();
    private static volatile Field[] fields;
    private static volatile boolean broken;

    private CraftCounts() {
    }

    public static long of(Store<EntityStore> store, Ref<EntityStore> ref, CraftingRecipe recipe, int quantity) {
        long fromJob = fromQueuedJob(store, ref, recipe, quantity);
        if (fromJob > 0) {
            return fromJob;
        }
        return timed(recipe) ? 1L : Math.max(1L, quantity);
    }

    /** True when the recipe has a craft time, so every finished unit fires its own event. */
    public static boolean timed(CraftingRecipe recipe) {
        try {
            return recipe != null && recipe.getTimeSeconds() > 0f;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /** The units the head job of this player's queue finished since its last event, or -1 when there is none. */
    private static long fromQueuedJob(Store<EntityStore> store, Ref<EntityStore> ref, CraftingRecipe recipe, int quantity) {
        if (broken || store == null || ref == null || recipe == null) {
            return -1;
        }
        try {
            CraftingManager manager = store.getComponent(ref, CraftingManager.getComponentType());
            Field[] f = fields();
            if (manager == null || f == null) {
                return -1;
            }
            Object job = ((Queue<?>) f[0].get(manager)).peek();
            if (job == null || f[1].get(job) != recipe || f[2].getInt(job) != quantity) {
                return -1;
            }
            long completed = f[3].getInt(job);
            synchronized (SEEN) {
                long[] seen = SEEN.get(job);
                if (seen == null) {
                    seen = new long[] {0, 0};
                    SEEN.put(job, seen);
                }
                if (completed == seen[0]) {
                    return seen[1];
                }
                long delta = completed - seen[0];
                seen[0] = completed;
                seen[1] = delta;
                return delta;
            }
        } catch (RuntimeException | LinkageError | ReflectiveOperationException e) {
            broken = true;
            return -1;
        }
    }

    private static Field[] fields() throws ReflectiveOperationException {
        Field[] f = fields;
        if (f == null) {
            Class<?> job = Class.forName("com.hypixel.hytale.builtin.crafting.component.CraftingManager$CraftingJob");
            f = new Field[] {
                    CraftingManager.class.getDeclaredField("queuedCraftingJobs"),
                    job.getDeclaredField("recipe"),
                    job.getDeclaredField("quantity"),
                    job.getDeclaredField("quantityCompleted")};
            for (Field x : f) {
                x.setAccessible(true);
            }
            fields = f;
        }
        return f;
    }
}
