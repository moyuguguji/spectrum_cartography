package com.spectrumcartography.geode;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * Persisted state stored on a Geode Compass ItemStack.
 */
public record GeodeCompassData(
        SearchState state,
        Optional<ResourceLocation> targetGeodeId,
        Optional<BlockPos> foundPos,
        Optional<ResourceLocation> foundDimension,
        int samplesChecked
) {
    public static final GeodeCompassData EMPTY = new GeodeCompassData(
            SearchState.IDLE,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            0
    );

    public enum SearchState {
        IDLE(0),
        SEARCHING(1),
        FOUND(2),
        NOT_FOUND(3);

        private final int id;

        SearchState(int id) {
            this.id = id;
        }

        public int id() {
            return this.id;
        }

        public static SearchState byId(int id) {
            return switch (id) {
                case 1 -> SEARCHING;
                case 2 -> FOUND;
                case 3 -> NOT_FOUND;
                default -> IDLE;
            };
        }

        public static final Codec<SearchState> CODEC = Codec.INT.xmap(SearchState::byId, SearchState::id);
    }

    public static final Codec<GeodeCompassData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            SearchState.CODEC.optionalFieldOf("state", SearchState.IDLE).forGetter(GeodeCompassData::state),
            ResourceLocation.CODEC.optionalFieldOf("target_geode_id").forGetter(GeodeCompassData::targetGeodeId),
            BlockPos.CODEC.optionalFieldOf("found_pos").forGetter(GeodeCompassData::foundPos),
            ResourceLocation.CODEC.optionalFieldOf("found_dimension").forGetter(GeodeCompassData::foundDimension),
            Codec.INT.optionalFieldOf("samples_checked", 0).forGetter(GeodeCompassData::samplesChecked)
    ).apply(instance, GeodeCompassData::new));

    public static final StreamCodec<ByteBuf, GeodeCompassData> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public GeodeCompassData decode(ByteBuf buf) {
            SearchState state = SearchState.byId(ByteBufCodecs.VAR_INT.decode(buf));
            Optional<ResourceLocation> target = buf.readBoolean() ? Optional.of(ResourceLocation.STREAM_CODEC.decode(buf)) : Optional.empty();
            Optional<BlockPos> pos = buf.readBoolean() ? Optional.of(BlockPos.STREAM_CODEC.decode(buf)) : Optional.empty();
            Optional<ResourceLocation> dim = buf.readBoolean() ? Optional.of(ResourceLocation.STREAM_CODEC.decode(buf)) : Optional.empty();
            int samples = ByteBufCodecs.VAR_INT.decode(buf);
            return new GeodeCompassData(state, target, pos, dim, samples);
        }

        @Override
        public void encode(ByteBuf buf, GeodeCompassData val) {
            ByteBufCodecs.VAR_INT.encode(buf, val.state.id());
            buf.writeBoolean(val.targetGeodeId.isPresent());
            val.targetGeodeId.ifPresent(id -> ResourceLocation.STREAM_CODEC.encode(buf, id));
            buf.writeBoolean(val.foundPos.isPresent());
            val.foundPos.ifPresent(p -> BlockPos.STREAM_CODEC.encode(buf, p));
            buf.writeBoolean(val.foundDimension.isPresent());
            val.foundDimension.ifPresent(d -> ResourceLocation.STREAM_CODEC.encode(buf, d));
            ByteBufCodecs.VAR_INT.encode(buf, val.samplesChecked);
        }
    };

    public GeodeCompassData withSearching(ResourceLocation geodeId) {
        return new GeodeCompassData(SearchState.SEARCHING, Optional.of(geodeId), Optional.empty(), Optional.empty(), 0);
    }

    public GeodeCompassData withFound(ResourceLocation geodeId, BlockPos pos, ResourceLocation dimension, int samples) {
        return new GeodeCompassData(SearchState.FOUND, Optional.of(geodeId), Optional.of(pos), Optional.of(dimension), samples);
    }

    public GeodeCompassData withNotFound(ResourceLocation geodeId, int samples) {
        return new GeodeCompassData(SearchState.NOT_FOUND, Optional.of(geodeId), Optional.empty(), Optional.empty(), samples);
    }

    public GeodeCompassData withProgress(ResourceLocation geodeId, int samples) {
        return new GeodeCompassData(SearchState.SEARCHING, Optional.of(geodeId), Optional.empty(), Optional.empty(), samples);
    }
}
