package com.oddlabs.tt.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_BUTTON_DOWN;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_MOTION;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_MOUSE_WHEEL;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_TEXT_INPUT;

import com.oddlabs.tt.window.SerializableDisplayMode;
import com.oddlabs.tt.window.Window;
import com.oddlabs.tt.window.WindowEventListener;
import com.oddlabs.tt.window.WindowSettings;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.joml.Vector2f;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

/// Tests focus gating and focus-loss state reset on {@link LWJGL3InputProvider}.
@NullMarked
final class LWJGL3InputProviderFocusTest {

  private static final class FakeWindow implements Window {
    boolean active = true;
    boolean mouseFocus = true;

    @Override
    public void create(SerializableDisplayMode mode, boolean fullscreen) {}

    @Override
    public WindowSettings getSettings() {
      return new WindowSettings();
    }

    @Override
    public void setSettings(WindowSettings settings) {}

    @Override
    public void setEventListener(@Nullable WindowEventListener listener) {}

    @Override
    public void close() {}

    @Override
    public void update() {}

    @Override
    public void pollEvents() {}

    @Override
    public void waitEvents(int timeoutMs) {}

    @Override
    public boolean isOpen() {
      return true;
    }

    @Override
    public boolean isCloseRequested() {
      return false;
    }

    @Override
    public void setCloseRequested(boolean value) {}

    @Override
    public boolean isActive() {
      return active;
    }

    @Override
    public boolean hasMouseFocus() {
      return mouseFocus;
    }

    @Override
    public boolean isVisible() {
      return true;
    }

    @Override
    public boolean isIconified() {
      return false;
    }

    @Override
    public boolean isMaximized() {
      return false;
    }

    @Override
    public boolean wasResized() {
      return false;
    }

    @Override
    public int getWidth() {
      return 800;
    }

    @Override
    public int getHeight() {
      return 600;
    }

    @Override
    public int getLogicalWidth() {
      return 800;
    }

    @Override
    public int getLogicalHeight() {
      return 600;
    }

    @Override
    public void setTitle(String title) {}

    @Override
    public void setVSyncEnabled(boolean enabled) {}

    @Override
    public void setFullscreen(boolean fullscreen) {}

    @Override
    public List<SerializableDisplayMode> getFullscreenDisplayModes() {
      return List.of();
    }

    @Override
    public List<SerializableDisplayMode> getWindowedDisplayModes() {
      return List.of();
    }

    @Override
    public SerializableDisplayMode getDisplayMode() {
      return new SerializableDisplayMode(800, 600, 32, 60);
    }

    @Override
    public void setDisplayMode(SerializableDisplayMode mode) {}

    @Override
    public void setIcon(Path imagePath) {}

    @Override
    public void restore() {}

    @Override
    public void minimize() {}

    @Override
    public void show() {}

    @Override
    public void focus() {}

    @Override
    public void makeCurrent() {}

    @Override
    public boolean isFullscreen() {
      return false;
    }

    @Override
    public Vector2f getMonitorPhysicalSize() {
      return new Vector2f(500, 300);
    }

    @Override
    public Vector2f getMonitorContentScale() {
      return new Vector2f(1f, 1f);
    }

    @Override
    public Vector2f getWindowContentScale() {
      return new Vector2f(1f, 1f);
    }

    @Override
    public float getPixelDensity() {
      return 1f;
    }

    @Override
    public boolean isExclusiveFullscreenMode(SerializableDisplayMode mode) {
      return false;
    }

    @Override
    public boolean isExclusiveFullscreen() {
      return false;
    }

    @Override
    public void updateSystemUI(boolean playing) {}

    @Override
    public void showOpenFileDialog(String filterName, String filterPattern, Consumer<@Nullable Path> callback) {}

    @Override
    public void showSaveFileDialog(
        String filterName, String filterPattern, @Nullable String defaultLocation, Consumer<@Nullable Path> callback) {}
  }

  @Test
  void testIgnoresEventsAndRawKeysWhileUnfocused() {
    var window = new FakeWindow();
    var provider = new LWJGL3InputProvider(window);

    window.active = false;
    try (MemoryStack stack = MemoryStack.stackPush()) {
      SDL_Event event = SDL_Event.calloc(stack);

      event.type(SDL_EVENT_MOUSE_MOTION);
      event.motion().x(120f);
      event.motion().y(140f);
      provider.processEvent(event);

      event.type(SDL_EVENT_MOUSE_WHEEL);
      event.wheel().x(1f);
      event.wheel().y(2f);
      provider.processEvent(event);

      event.type(SDL_EVENT_MOUSE_BUTTON_DOWN);
      event.button().button((byte) 1);
      provider.processEvent(event);

      event.type(SDL_EVENT_KEY_DOWN);
      event.key().scancode(4);
      provider.processEvent(event);

      event.type(SDL_EVENT_TEXT_INPUT);
      provider.processEvent(event);
    }

    assertEquals(0, provider.getMouseX());
    assertEquals(0, provider.getMouseY());
    assertFalse(provider.isButtonDown(0));
    assertFalse(provider.nextMouseEvent());
    assertFalse(provider.nextKeyboardEvent());
    assertFalse(provider.isKeyDown(4));
  }

  @Test
  void testFocusLostClearsQueuedEventsButtonsAndLastPosition() {
    var window = new FakeWindow();
    var provider = new LWJGL3InputProvider(window);
    AtomicInteger focusLostCalls = new AtomicInteger();
    provider.setFocusLostCallback(focusLostCalls::incrementAndGet);

    try (MemoryStack stack = MemoryStack.stackPush()) {
      SDL_Event event = SDL_Event.calloc(stack);

      event.type(SDL_EVENT_MOUSE_MOTION);
      event.motion().x(100f);
      event.motion().y(100f);
      provider.processEvent(event);

      assertTrue(provider.nextMouseEvent());
      assertEquals(100, provider.getEventX());
      assertEquals(499, provider.getEventY());

      event.type(SDL_EVENT_MOUSE_BUTTON_DOWN);
      event.button().button((byte) 1);
      provider.processEvent(event);

      event.type(SDL_EVENT_MOUSE_WHEEL);
      event.wheel().y(1f);
      provider.processEvent(event);

      event.type(SDL_EVENT_KEY_DOWN);
      event.key().scancode(4);
      provider.processEvent(event);
    }

    assertTrue(provider.isButtonDown(0));

    provider.onFocusLost();

    assertEquals(1, focusLostCalls.get());
    assertFalse(provider.isButtonDown(0));
    assertFalse(provider.nextMouseEvent());
    assertFalse(provider.nextKeyboardEvent());

    // After focus loss resets lastPhysicalX/Y, the same coordinate must be accepted again.
    try (MemoryStack stack = MemoryStack.stackPush()) {
      SDL_Event event = SDL_Event.calloc(stack);
      event.type(SDL_EVENT_MOUSE_MOTION);
      event.motion().x(100f);
      event.motion().y(100f);
      provider.processEvent(event);
    }

    assertTrue(provider.nextMouseEvent());
    assertEquals(100, provider.getEventX());
    assertEquals(499, provider.getEventY());
  }

  @Test
  void testOnResizedInvokesCallbackAndResetsLastMousePosition() {
    var window = new FakeWindow();
    var provider = new LWJGL3InputProvider(window);
    AtomicInteger resizedW = new AtomicInteger();
    AtomicInteger resizedH = new AtomicInteger();
    provider.setResizedCallback((w, h) -> {
      resizedW.set(w);
      resizedH.set(h);
    });

    try (MemoryStack stack = MemoryStack.stackPush()) {
      SDL_Event event = SDL_Event.calloc(stack);
      event.type(SDL_EVENT_MOUSE_MOTION);
      event.motion().x(100f);
      event.motion().y(100f);
      provider.processEvent(event);
    }

    assertTrue(provider.nextMouseEvent());
    assertFalse(provider.nextMouseEvent());

    provider.onResized(1920, 1080);

    assertEquals(1920, resizedW.get());
    assertEquals(1080, resizedH.get());

    try (MemoryStack stack = MemoryStack.stackPush()) {
      SDL_Event event = SDL_Event.calloc(stack);
      event.type(SDL_EVENT_MOUSE_MOTION);
      event.motion().x(100f);
      event.motion().y(100f);
      provider.processEvent(event);
    }

    assertTrue(provider.nextMouseEvent());
  }
}
