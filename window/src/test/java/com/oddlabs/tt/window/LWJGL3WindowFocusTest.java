package com.oddlabs.tt.window;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_QUIT;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_CLOSE_REQUESTED;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_DISPLAY_SCALE_CHANGED;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_ENTER_FULLSCREEN;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_GAINED;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_FOCUS_LOST;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_LEAVE_FULLSCREEN;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_MINIMIZED;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_MOUSE_ENTER;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_MOUSE_LEAVE;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_RESTORED;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_WINDOW_SHOWN;

import org.joml.Vector2f;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.lwjgl.sdl.SDL_Event;

/// Tests focus, mouse-focus, and minimize lifecycle transitions on {@link LWJGL3Window}.
@NullMarked
final class LWJGL3WindowFocusTest {

  private static final class RecordingListener implements WindowEventListener {
    int focusGainedCount;
    int focusLostCount;
    int resizedCount;
    int lastResizedWidth;
    int lastResizedHeight;

    @Override
    public void handleSDLEvent(SDL_Event event) {}

    @Override
    public void onFocusGained() {
      focusGainedCount++;
    }

    @Override
    public void onFocusLost() {
      focusLostCount++;
    }

    @Override
    public void onResized(int width, int height) {
      resizedCount++;
      lastResizedWidth = width;
      lastResizedHeight = height;
    }
  }

  @Test
  void testFocusGainedAndLostUpdatesStateAndNotifiesListener() {
    var window = new LWJGL3Window(new WindowSettings(), false);
    var listener = new RecordingListener();
    window.setEventListener(listener);

    assertFalse(window.isActive());

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_FOCUS_GAINED);
    assertTrue(window.isActive());
    assertEquals(1, listener.focusGainedCount);
    assertEquals(0, listener.focusLostCount);

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_FOCUS_LOST);
    assertFalse(window.isActive());
    assertEquals(1, listener.focusGainedCount);
    assertEquals(1, listener.focusLostCount);
  }

  @Test
  void testMouseEnterAndLeaveTracksMouseFocusIndependently() {
    var window = new LWJGL3Window(new WindowSettings(), false);

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_FOCUS_GAINED);
    assertTrue(window.isActive());
    assertFalse(window.hasMouseFocus());

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_MOUSE_ENTER);
    assertTrue(window.hasMouseFocus());
    assertTrue(window.isActive());

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_MOUSE_LEAVE);
    assertFalse(window.hasMouseFocus());
    assertTrue(window.isActive());

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_MOUSE_ENTER);
    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_FOCUS_LOST);
    assertFalse(window.isActive());
    assertTrue(window.hasMouseFocus());
  }

  @Test
  void testMinimizeClearsActiveAndMouseFocusAndNotifiesOnlyWhenActive() {
    var window = new LWJGL3Window(new WindowSettings(), false);
    var listener = new RecordingListener();
    window.setEventListener(listener);

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_MINIMIZED);
    assertFalse(window.isActive());
    assertFalse(window.hasMouseFocus());
    assertEquals(0, listener.focusLostCount);

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_FOCUS_GAINED);
    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_MOUSE_ENTER);
    assertTrue(window.isActive());
    assertTrue(window.hasMouseFocus());

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_MINIMIZED);
    assertFalse(window.isActive());
    assertFalse(window.hasMouseFocus());
    assertEquals(1, listener.focusLostCount);
  }

  @Test
  void testGlobalMousePositionReturnsFalseWithoutWindowHandle() {
    var window = new LWJGL3Window(new WindowSettings(), false);
    var out = new Vector2f(12f, 34f);

    assertFalse(window.getGlobalMousePositionRelativeToWindow(out));
    assertEquals(12f, out.x);
    assertEquals(34f, out.y);
  }

  @Test
  void testFullscreenAndScaleEventsSetResizedAndNotifyListener() {
    var window = new LWJGL3Window(new WindowSettings(), false);
    var listener = new RecordingListener();
    window.setEventListener(listener);

    assertFalse(window.wasResized());

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_ENTER_FULLSCREEN);
    assertTrue(window.wasResized());
    assertEquals(1, listener.resizedCount);
    assertEquals(window.getWidth(), listener.lastResizedWidth);
    assertEquals(window.getHeight(), listener.lastResizedHeight);

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_LEAVE_FULLSCREEN);
    assertTrue(window.wasResized());
    assertEquals(2, listener.resizedCount);

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_DISPLAY_SCALE_CHANGED);
    assertTrue(window.wasResized());
    assertEquals(3, listener.resizedCount);
  }

  @Test
  void testShownAndRestoredDoNotMarkActiveWithoutFocusedWindow() {
    var window = new LWJGL3Window(new WindowSettings(), false);

    assertFalse(window.isActive());

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_SHOWN);
    assertFalse(window.isActive());

    window.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_RESTORED);
    assertFalse(window.isActive());
  }

  @Test
  void testQuitAndWindowCloseRequestedSetCloseRequested() {
    var quitWindow = new LWJGL3Window(new WindowSettings(), false);
    assertFalse(quitWindow.isCloseRequested());
    quitWindow.handleWindowLifecycleEvent(SDL_EVENT_QUIT);
    assertTrue(quitWindow.isCloseRequested());

    var closeWindow = new LWJGL3Window(new WindowSettings(), false);
    assertFalse(closeWindow.isCloseRequested());
    closeWindow.handleWindowLifecycleEvent(SDL_EVENT_WINDOW_CLOSE_REQUESTED);
    assertTrue(closeWindow.isCloseRequested());
  }
}
