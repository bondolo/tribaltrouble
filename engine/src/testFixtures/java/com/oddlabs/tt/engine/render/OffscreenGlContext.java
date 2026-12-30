package com.oddlabs.tt.engine.render;

import java.util.Locale;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.CGL;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/// Offscreen OpenGL 4.1 Core context helper for headless GL unit tests via macOS CGL or a hidden SDL window.
@NullMarked
public final class OffscreenGlContext implements AutoCloseable {
  private static final int CGL_OPENGL_4_1_CORE = 0x4100;

  private final boolean macCgl;
  private final long cglContext;
  private final long cglPixelFormat;
  private final long sdlWindow;
  private final long sdlContext;

  private OffscreenGlContext(boolean macCgl, long cglContext, long cglPixelFormat, long sdlWindow, long sdlContext) {
    this.macCgl = macCgl;
    this.cglContext = cglContext;
    this.cglPixelFormat = cglPixelFormat;
    this.sdlWindow = sdlWindow;
    this.sdlContext = sdlContext;
  }

  /// Creates and makes current an offscreen OpenGL 4.1 Core context, or returns `null` if unavailable.
  public static @Nullable OffscreenGlContext createIfSupported() {
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    if (os.contains("mac")) {
      return createMacCgl();
    }
    return createHiddenSdl();
  }

  /// Drains any pre-existing OpenGL error flags before assertions.
  public static void clearGlErrors() {
    while (GL11.glGetError() != GL11.GL_NO_ERROR) {
      // Drain prior context errors before assertions.
    }
  }

  private static OffscreenGlContext createMacCgl() {
    try (MemoryStack stack = MemoryStack.stackPush()) {
      var attribs = stack.ints(CGL.kCGLPFAOpenGLProfile, CGL_OPENGL_4_1_CORE, CGL.kCGLPFAAccelerated, 0);
      PointerBuffer pix = stack.mallocPointer(1);
      var numPix = stack.mallocInt(1);
      int err = CGL.CGLChoosePixelFormat(attribs, pix, numPix);
      if (err != CGL.kCGLNoError || pix.get(0) == MemoryUtil.NULL) {
        throw new IllegalStateException("CGLChoosePixelFormat failed: " + CGL.CGLErrorString(err));
      }
      long pixelFormat = pix.get(0);
      PointerBuffer ctx = stack.mallocPointer(1);
      err = CGL.CGLCreateContext(pixelFormat, MemoryUtil.NULL, ctx);
      if (err != CGL.kCGLNoError || ctx.get(0) == MemoryUtil.NULL) {
        CGL.CGLDestroyPixelFormat(pixelFormat);
        throw new IllegalStateException("CGLCreateContext failed: " + CGL.CGLErrorString(err));
      }
      long context = ctx.get(0);
      err = CGL.CGLSetCurrentContext(context);
      if (err != CGL.kCGLNoError) {
        CGL.CGLDestroyContext(context);
        CGL.CGLDestroyPixelFormat(pixelFormat);
        throw new IllegalStateException("CGLSetCurrentContext failed: " + CGL.CGLErrorString(err));
      }
      GL.createCapabilities();
      return new OffscreenGlContext(true, context, pixelFormat, MemoryUtil.NULL, MemoryUtil.NULL);
    }
  }

  private static @Nullable OffscreenGlContext createHiddenSdl() {
    if (!SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO)) {
      return null;
    }
    SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MAJOR_VERSION, 4);
    SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MINOR_VERSION, 1);
    SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_PROFILE_MASK, SDLVideo.SDL_GL_CONTEXT_PROFILE_CORE);
    long window =
        SDLVideo.SDL_CreateWindow("gl-smoke", 64, 64, SDLVideo.SDL_WINDOW_OPENGL | SDLVideo.SDL_WINDOW_HIDDEN);
    if (window == MemoryUtil.NULL) {
      return null;
    }
    long context = SDLVideo.SDL_GL_CreateContext(window);
    if (context == MemoryUtil.NULL) {
      SDLVideo.SDL_DestroyWindow(window);
      return null;
    }
    SDLVideo.SDL_GL_MakeCurrent(window, context);
    GL.createCapabilities();
    return new OffscreenGlContext(false, MemoryUtil.NULL, MemoryUtil.NULL, window, context);
  }

  @Override
  public void close() {
    GL.setCapabilities(null);
    if (macCgl) {
      CGL.CGLSetCurrentContext(MemoryUtil.NULL);
      CGL.CGLDestroyContext(cglContext);
      CGL.CGLDestroyPixelFormat(cglPixelFormat);
    } else {
      SDLVideo.SDL_GL_DestroyContext(sdlContext);
      SDLVideo.SDL_DestroyWindow(sdlWindow);
    }
  }
}
