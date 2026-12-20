package com.spectrumcartography.geode;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-dimension persistent cache of visited geode positions.
 * Once a player enters within 20 blocks of a located geode, its position is stored here so
 * future Geode Compass searches skip it and locate the next unvisited geode instead.
 */
public final class GeodeVisitedSavedData extends SavedData {
    private static final String DATA_NAME = "spectrum_cartography_visited_geodes";
    private static final String TAG_ENTRIES = "entries";
    private static final String TAG_GEODE_ID = "geode_id";
    private static final String TAG_POSITIONS = "positions";

    private final Map<ResourceLocation, Set<BlockPos>> visitedByGeode = new ConcurrentHashMap<>();

    public GeodeVisitedSavedData() {
    }

    public static GeodeVisitedSavedData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new Factory<>(GeodeVisitedSavedData::new, GeodeVisitedSavedData::load),
                DATA_NAME
        );
    }

    public static GeodeVisitedSavedData load(CompoundTag tag, HolderLookup.Provider lookup) {
        GeodeVisitedSavedData data = new GeodeVisitedSavedData();
        if (!tag.contains(TAG_ENTRIES, Tag.TAG_LIST)) {
            return data;
        }
        ListTag entries = tag.getList(TAG_ENTRIES, Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            ResourceLocation geodeId = ResourceLocation.tryParse(entry.getString(TAG_GEODE_ID));
            if (geodeId == null || !entry.contains(TAG_POSITIONS, Tag.TAG_LIST)) {
                continue;
            }
            Set<BlockPos> positions = ConcurrentHashMap.newKeySet();
            ListTag posList = entry.getList(TAG_POSITIONS, Tag.TAG_COMPOUND);
            for (int j = 0; j < posList.size(); j++) {
                NbtUtils.readBlockPos(posList.getCompound(j), "pos").ifPresent(positions::add);
            }
            if (!positions.isEmpty()) {
                data.visitedByGeode.put(geodeId, positions);
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        ListTag entries = new ListTag();
        for (Map.Entry<ResourceLocation, Set<BlockPos>> entry : visitedByGeode.entrySet()) {
            Set<BlockPos> positions = entry.getValue();
            if (positions.isEmpty()) {
                continue;
            }
            CompoundTag entryTag = new CompoundTag();
            entryTag.putString(TAG_GEODE_ID, entry.getKey().toString());
            ListTag posList = new ListTag();
            for (BlockPos pos : positions) {
                CompoundTag posTag = new CompoundTag();
                posTag.put("pos", NbtUtils.writeBlockPos(pos));
                posList.add(posTag);
            }
            entryTag.put(TAG_POSITIONS, posList);
            entries.add(entryTag);
        }
        tag.put(TAG_ENTRIES, entries);
        return tag;
    }

    /**
     * Records a geode position as visited. Returns true only if it was newly added.
     */
    public boolean markVisited(ResourceLocation geodeId, BlockPos pos) {
        Set<BlockPos> positions = visitedByGeode.computeIfAbsent(geodeId, ignored -> ConcurrentHashMap.newKeySet());
        boolean added = positions.add(pos.immutable());
        if (added) {
            setDirty();
        }
        return added;
    }

    /**
     * Returns an immutable snapshot safe for passing to background scanner threads.
     */
    public Set<BlockPos> getVisitedSnapshot(ResourceLocation geodeId) {
        Set<BlockPos> positions = visitedByGeode.get(geodeId);
        if (positions == null || positions.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(positions);
    }
}
