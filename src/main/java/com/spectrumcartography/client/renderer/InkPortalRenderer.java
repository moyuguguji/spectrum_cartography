package com.spectrumcartography.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.spectrumcartography.SpectrumCartography;
import com.spectrumcartography.portal.InkPortalEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/**
 * Renders the animated swirling Spectrum Ink Portal gateway with layered rotating vortex planes
 * and a subtle floating destination + countdown label when nearby.
 */
public class InkPortalRenderer extends EntityRenderer<InkPortalEntity> {
    private static final ResourceLocation PORTAL_TEXTURE =
            ResourceLocation.fromNamespaceAndPath(SpectrumCartography.MOD_ID, "textures/entity/ink_portal.png");

    public InkPortalRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public ResourceLocation getTextureLocation(InkPortalEntity entity) {
        return PORTAL_TEXTURE;
    }

    @Override
    public void render(
            InkPortalEntity entity,
            float entityYaw,
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int packedLight
    ) {
        super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);

        float age = entity.getAgeTicks() + partialTick;
        int remaining = entity.getRemainingTicks();

        // Smooth pop-in (first 12 ticks) and shrink-out (last 20 ticks)
        float openScale = Mth.clamp(age / 12.0F, 0.05F, 1.0F);
        float closeScale = remaining < 20 ? Mth.clamp((remaining - partialTick) / 20.0F, 0.05F, 1.0F) : 1.0F;
        float pulse = 1.0F + 0.04F * Mth.sin(age * 0.15F);
        float totalScale = openScale * closeScale * pulse;

        int rgb = entity.getPortalColor();
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;

        poseStack.pushPose();
        poseStack.translate(0.0, 1.2, 0.0);
        poseStack.mulPose(Axis.YP.rotationDegrees(-entity.getYRot()));

        VertexConsumer consumer = bufferSource.getBuffer(RenderType.entityTranslucentEmissive(PORTAL_TEXTURE));

        // Outer swirling ink rift (tall oval)
        poseStack.pushPose();
        poseStack.scale(0.85F * totalScale, 1.25F * totalScale, 1.0F);
        poseStack.mulPose(Axis.ZP.rotationDegrees(age * 2.2F));
        renderDoubleSidedQuad(poseStack, consumer, r, g, b, 230);
        poseStack.popPose();

        // Inner counter-rotating bright core
        poseStack.pushPose();
        poseStack.translate(0.0, 0.0, 0.015);
        poseStack.scale(0.62F * totalScale, 0.92F * totalScale, 1.0F);
        poseStack.mulPose(Axis.ZP.rotationDegrees(-age * 3.8F));
        int coreR = Math.min(255, r + 60);
        int coreG = Math.min(255, g + 80);
        int coreB = Math.min(255, b + 40);
        renderDoubleSidedQuad(poseStack, consumer, coreR, coreG, coreB, 210);
        poseStack.popPose();

        poseStack.popPose();

        // Render floating label + countdown timer when within 12 blocks
        double distSq = this.entityRenderDispatcher.distanceToSqr(entity);
        if (distSq <= 144.0) {
            renderPortalLabel(entity, poseStack, bufferSource);
        }
    }

    private static void renderDoubleSidedQuad(
            PoseStack poseStack,
            VertexConsumer consumer,
            int r,
            int g,
            int b,
            int a
    ) {
        PoseStack.Pose pose = poseStack.last();
        // Front face
        vertex(consumer, pose, -1.0F, -1.0F, 0.0F, 0.0F, 1.0F, r, g, b, a, 0.0F, 0.0F, 1.0F);
        vertex(consumer, pose, 1.0F, -1.0F, 0.0F, 1.0F, 1.0F, r, g, b, a, 0.0F, 0.0F, 1.0F);
        vertex(consumer, pose, 1.0F, 1.0F, 0.0F, 1.0F, 0.0F, r, g, b, a, 0.0F, 0.0F, 1.0F);
        vertex(consumer, pose, -1.0F, 1.0F, 0.0F, 0.0F, 0.0F, r, g, b, a, 0.0F, 0.0F, 1.0F);
        // Back face
        vertex(consumer, pose, -1.0F, 1.0F, 0.0F, 0.0F, 0.0F, r, g, b, a, 0.0F, 0.0F, -1.0F);
        vertex(consumer, pose, 1.0F, 1.0F, 0.0F, 1.0F, 0.0F, r, g, b, a, 0.0F, 0.0F, -1.0F);
        vertex(consumer, pose, 1.0F, -1.0F, 0.0F, 1.0F, 1.0F, r, g, b, a, 0.0F, 0.0F, -1.0F);
        vertex(consumer, pose, -1.0F, -1.0F, 0.0F, 0.0F, 1.0F, r, g, b, a, 0.0F, 0.0F, -1.0F);
    }

    private static void vertex(
            VertexConsumer consumer,
            PoseStack.Pose pose,
            float x,
            float y,
            float z,
            float u,
            float v,
            int r,
            int g,
            int b,
            int a,
            float nx,
            float ny,
            float nz
    ) {
        consumer.addVertex(pose, x, y, z)
                .setColor(r, g, b, a)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT)
                .setNormal(pose, nx, ny, nz);
    }

    private void renderPortalLabel(InkPortalEntity entity, PoseStack poseStack, MultiBufferSource bufferSource) {
        int totalSec = Math.max(0, entity.getRemainingTicks() / 20);
        int mins = totalSec / 60;
        int secs = totalSec % 60;
        String timeStr = String.format("%d:%02d", mins, secs);

        String baseLabel = entity.getPortalLabel();
        Component text = (baseLabel.isEmpty()
                ? Component.translatable(entity.isReturnPortal()
                ? "entity.spectrum_cartography.ink_portal.return_label"
                : "entity.spectrum_cartography.ink_portal")
                : Component.literal(baseLabel))
                .copy()
                .append(Component.literal(" [" + timeStr + "]").withStyle(
                        entity.isReturnPortal() ? ChatFormatting.AQUA : ChatFormatting.LIGHT_PURPLE
                ));

        poseStack.pushPose();
        poseStack.translate(0.0, 2.65, 0.0);
        poseStack.mulPose(this.entityRenderDispatcher.cameraOrientation());
        poseStack.scale(0.022F, -0.022F, 0.022F);

        Matrix4f matrix = poseStack.last().pose();
        Font font = this.getFont();
        float xOffset = -font.width(text) / 2.0F;
        font.drawInBatch(text, xOffset, 0.0F, 0xFFFFFFFF, false, matrix, bufferSource, Font.DisplayMode.NORMAL, 0x66000000, LightTexture.FULL_BRIGHT);
        poseStack.popPose();
    }
}
