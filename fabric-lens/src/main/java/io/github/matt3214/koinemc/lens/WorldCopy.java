package io.github.matt3214.koinemc.lens;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;

/**
 * A copy of the rendered world (before any GUI is drawn) so the lens can show the
 * world behind the English UI instead of the Greek UI.
 */
public final class WorldCopy {
    static final Identifier ID = Identifier.fromNamespaceAndPath(KoineLens.MOD_ID, "world_copy");
    private static Holder holder;
    private static int w, h;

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
            this.texture = device.createTexture(() -> "Koine Lens world copy",
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, TextureFormat.RGBA8, width, height, 1, 1);
            this.textureView = device.createTextureView(this.texture);
        }
    }

    private WorldCopy() {}

    /** Copies the main framebuffer. Call before the GUI is drawn. */
    public static boolean capture() {
        try {
            Minecraft mc = Minecraft.getInstance();
            RenderTarget main = mc.getMainRenderTarget();
            GpuTexture src = main.getColorTexture();
            if (src == null) return false;
            if (holder == null) {
                holder = new Holder();
                mc.getTextureManager().register(ID, holder);
            }
            if (w != main.width || h != main.height || !holder.ready()) {
                w = main.width;
                h = main.height;
                holder.resize(w, h);
            }
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(src, holder.getTexture(), 0, 0, 0, 0, 0, w, h);
            return true;
        } catch (Throwable t) {
            KoineLens.LOG.warn("Lens could not copy the world image; using a plain background", t);
            return false;
        }
    }

    /** Draws the part of the copy under the given GUI rectangle. Framebuffer rows run bottom-up. */
    public static void blit(GuiGraphics g, int x0, int y0, int x1, int y1) {
        float gw = g.guiWidth(), gh = g.guiHeight();
        g.blit(ID, x0, y0, x1, y1, x0 / gw, x1 / gw, 1f - y0 / gh, 1f - y1 / gh);
    }
}
