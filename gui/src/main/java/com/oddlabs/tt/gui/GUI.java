package com.oddlabs.tt.gui;

import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.base.event.LocalEventQueue;
import com.oddlabs.tt.base.global.Settings;
import com.oddlabs.tt.engine.render.GUIRenderer;
import com.oddlabs.tt.engine.render.state.BlendMode;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.tt.window.Window;
import com.oddlabs.tt.window.WindowSettings;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import org.jspecify.annotations.Nullable;

/// Container for the 2D user interface.
public final class GUI implements AutoCloseable {
  private final Skin skin;
  private final LocalInput localInput;
  private final Window window;
  private final LocalEventQueue eventQueue;
  private final Settings settings;
  private final Runnable shutdownHandler;
  private final @Nullable Runnable progressUpdater;
  private final DoubleSupplier fpsSupplier;
  private @Nullable Runnable movieRecordingStarter;
  private final GUIRenderer guiRenderer = new GUIRenderer();
  private GUIRoot currentRoot;
  private @Nullable Runnable closeHandler;
  private @Nullable Runnable errorAudioHandler;

  public GUI(
      LocalInput localInput,
      Skin skin,
      Window window,
      LocalEventQueue eventQueue,
      Settings settings,
      Runnable shutdownHandler,
      @Nullable Runnable progressUpdater,
      DoubleSupplier fpsSupplier) {
    this.localInput = localInput;
    this.skin = skin;
    this.window = window;
    this.eventQueue = eventQueue;
    this.settings = settings;
    this.shutdownHandler = shutdownHandler;
    this.progressUpdater = progressUpdater;
    this.fpsSupplier = fpsSupplier;
    this.currentRoot = createRoot();
    this.localInput.setResizedCallback(this::onDisplayChanged);
    this.localInput.setFocusLostCallback(this::onFocusLost);
  }

  public GUI(
      LocalInput localInput,
      Window window,
      LocalEventQueue eventQueue,
      Settings settings,
      Runnable shutdownHandler,
      @Nullable Runnable progressUpdater,
      DoubleSupplier fpsSupplier) {
    this(
        localInput,
        new Skin("/gui/gui_skin.xml"),
        window,
        eventQueue,
        settings,
        shutdownHandler,
        progressUpdater,
        fpsSupplier);
  }

  public GUI(
      LocalInput localInput,
      Window window,
      LocalEventQueue eventQueue,
      Settings settings,
      Runnable shutdownHandler,
      @Nullable Runnable progressUpdater) {
    this(localInput, window, eventQueue, settings, shutdownHandler, progressUpdater, () -> 0.0);
  }

  public DoubleSupplier getFpsSupplier() {
    return fpsSupplier;
  }

  public Window getWindow() {
    return window;
  }

  public LocalEventQueue getEventQueue() {
    return eventQueue;
  }

  public AnimationManager getAnimationManager() {
    return eventQueue.getManager();
  }

  public Settings getSettings() {
    return settings;
  }

  public Runnable getShutdownHandler() {
    return shutdownHandler;
  }

  public float getTime() {
    return eventQueue.getTime();
  }

  public void setMovieRecordingStarter(@Nullable Runnable movieRecordingStarter) {
    this.movieRecordingStarter = movieRecordingStarter;
  }

  public void setErrorAudioHandler(@Nullable Runnable handler) {
    this.errorAudioHandler = handler;
  }

  public void playErrorAudio() {
    var handler = errorAudioHandler;
    if (handler != null) {
      try {
        handler.run();
      } catch (Exception _) {
        // Ignore audio errors
      }
    }
  }

  public void startMovieRecording() {
    if (movieRecordingStarter != null) {
      movieRecordingStarter.run();
    }
  }

  public void toggleFullscreen() {
    try {
      boolean fs = !window.isFullscreen();
      window.setFullscreen(fs);
      WindowSettings.from(settings).fullscreen = fs;
    } catch (Exception e) {
      throw new IllegalStateException("Mode switching failed", e);
    }
  }

  public Skin getSkin() {
    return skin;
  }

  public LocalInput getLocalInput() {
    return localInput;
  }

  public void setCloseHandler(@Nullable Runnable closeHandler) {
    this.closeHandler = closeHandler;
  }

  public void tick() {
    localInput.poll(getGUIRoot());
  }

  private void onFocusLost() {
    currentRoot.getInputState().cancelMouse();
  }

  private void onDisplayChanged(int width, int height) {
    if (width > 0 && height > 0) {
      currentRoot.displayChanged(width, height);
      currentRoot.mousePick();
      localInput.getPointerInput().reapplyCursor();
    }
  }

  public void onCloseRequested() {
    if (closeHandler != null) {
      closeHandler.run();
    } else {
      shutdownHandler.run();
    }
  }

  public void updateProgress() {
    if (progressUpdater != null) {
      progressUpdater.run();
    }
  }

  public GUIRoot createRoot() {
    GUIRoot gui_root = new GUIRoot(this, skin);
    // This happens early before the viewport is fully initialized
    gui_root.displayChanged(window.getWidth(), window.getHeight());
    return gui_root;
  }

  public GUIRoot getRoot() {
    return currentRoot;
  }

  public GUIRoot getGUIRoot() {
    return currentRoot;
  }

  public void setRoot(GUIRoot root) {
    this.currentRoot = root;
    root.updateCursor();
  }

  public GUIRenderer getRenderer() {
    return guiRenderer;
  }

  @Override
  public void close() {
    localInput.setResizedCallback(null);
    localInput.setFocusLostCallback(null);
    guiRenderer.close();
  }

  public void render(RenderContext context, @Nullable ToolTip sceneToolTip, @Nullable Consumer<GUIRenderer> overlay) {
    GUIRoot guiRoot = this.currentRoot;
    try (var _ = context.withBlendMode(BlendMode.PREMULTIPLIED)) {
      guiRenderer.renderFrame(
          context,
          guiRoot.getWidth(),
          guiRoot.getHeight(),
          () -> {
            guiRoot.render(guiRenderer);
            guiRoot.renderTopmost(guiRenderer, sceneToolTip);
            if (overlay != null) {
              overlay.accept(guiRenderer);
            }
          });
    }
  }

  public void render(RenderContext context, @Nullable ToolTip sceneToolTip) {
    render(context, sceneToolTip, null);
  }

  public void render(RenderContext context) {
    render(context, null, null);
  }
}
