package io.github.matt3214.koinemc.lens;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;

/**
 * A snapshot of the main framebuffer. The lens takes two: the world before any GUI
 * (its background) and the finished Greek GUI (to round off the corners of the box).
 */
public final class ScreenCopy {
    public static final ScreenCopy WORLD = new ScreenCopy("world_copy");
    public static final ScreenCopy GUI = new ScreenCopy("gui_copy");

    private final Identifier id;
    private Holder holder;
    private int w, h;

    private static final class Holder extends AbstractTexture {
        Holder() {
            this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        }

        boolean ready() {
            return this.texture != null;
        }

        void resize(int width, int height) {
            close();
            GpuDevice device = RenderSystem.getDevice();
            this.texture = device.createTexture(() -> "Koine Lens copy",
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, TextureFormat.RGBA8, width, height, 1, 1);
            this.textureView = device.createTextureView(this.texture);
        }
    }

    private ScreenCopy(String name) {
        this.id = Identifier.fromNamespaceAndPath(KoineLens.MOD_ID, name);
    }

    public boolean capture() {
        try {
            Minecraft mc = Minecraft.getInstance();
            RenderTarget main = mc.getMainRenderTarget();
            GpuTexture src = main.getColorTexture();
            if (src == null) return false;
            if (holder == null) {
                holder = new Holder();
                mc.getTextureManager().register(id, holder);
            }
            if (w != main.width || h != main.height || !holder.ready()) {
                w = main.width;
                h = main.height;
                holder.resize(w, h);
            }
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(src, holder.getTexture(), 0, 0, 0, 0, 0, w, h);
            return true;
        } catch (Throwable t) {
            KoineLens.LOG.warn("Lens could not copy the screen image", t);
            return false;
        }
    }

    /**
     * Draws framebuffer pixels [x, x+width) x [y, y+height) (top-left origin) at the same
     * place. The pose must map one unit to one framebuffer pixel. Rows run bottom-up in
     * the framebuffer, hence the negative v height.
     */
    public void blitPixels(GuiGraphics g, int x, int y, int width, int height) {
        blitPixels(g, x, y, width, height, x, y, width, height);
    }

    /** Draws source pixels [sx, sx+sw) x [sy, sy+sh) into the destination rectangle (scaled). */
    public void blitPixels(GuiGraphics g, int x, int y, int width, int height, float sx, float sy, int sw, int sh) {
        if (width <= 0 || height <= 0 || sw <= 0 || sh <= 0 || w == 0) return;
        g.blit(RenderPipelines.GUI_OPAQUE_TEXTURED_BACKGROUND, id, x, y, sx, h - sy, width, height, sw, -sh, w, h);
    }
}
