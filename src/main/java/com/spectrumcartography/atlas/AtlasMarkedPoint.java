package com.spectrumcartography.atlas;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

/**
 * A player-marked destination stored on an Artisan's Atlas ItemStack.
 */
public record AtlasMarkedPoint(BlockPos pos, ResourceLocation dimension, String name) {
    public static final int MAX_NAME_LENGTH = 32;

    public AtlasMarkedPoint {
        name = sanitizeName(name);
    }

    public static String sanitizeName(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.strip();
        if (trimmed.length() > MAX_NAME_LENGTH) {
            trimmed = trimmed.substring(0, MAX_NAME_LENGTH).strip();
        }
        return trimmed;
    }

    public String displayName() {
        if (!name.isEmpty()) {
            return name;
        }
        return "(" + pos.getX() + ", " + pos.getZ() + ")";
    }

    public static final Codec<AtlasMarkedPoint> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(AtlasMarkedPoint::pos),
            ResourceLocation.CODEC.fieldOf("dimension").forGetter(AtlasMarkedPoint::dimension),
            Codec.STRING.optionalFieldOf("name", "").forGetter(AtlasMarkedPoint::name)
    ).apply(instance, AtlasMarkedPoint::new));

    public static final StreamCodec<ByteBuf, AtlasMarkedPoint> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, AtlasMarkedPoint::pos,
            ResourceLocation.STREAM_CODEC, AtlasMarkedPoint::dimension,
            ByteBufCodecs.STRING_UTF8, AtlasMarkedPoint::name,
            AtlasMarkedPoint::new
    );
}
