package com.oddlabs.tt.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.input.GameAction;
import com.oddlabs.tt.input.InputManager;
import com.oddlabs.tt.input.InputProvider;
import com.oddlabs.tt.input.Key;
import com.oddlabs.tt.input.KeyboardEvent;
import com.oddlabs.tt.input.Modifier;
import com.oddlabs.tt.window.SerializableDisplayMode;
import com.oddlabs.tt.window.Window;
import com.oddlabs.tt.window.WindowEventListener;
import com.oddlabs.tt.window.WindowSettings;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.joml.Vector2f;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/// Tests focus-loss cleanup across {@link LocalInput} and {@link PointerInput}.
@NullMarked
final class LocalInputFocusTest {

  private static final class FakeWindow implements Window {
    boolean active = true;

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

  private static final class FakeInputProvider implements InputProvider<Long> {
    int remainingKeyboardEvents = 2;
    int remainingMouseEvents = 2;

    @Override
    public void pollKeyboard() {}

    @Override
    public boolean nextKeyboardEvent() {
      if (remainingKeyboardEvents > 0) {
        remainingKeyboardEvents--;
        return true;
      }
      return false;
    }

    @Override
    public int getEventKey() {
      return 0;
    }

    @Override
    public boolean getEventKeyState() {
      return false;
    }

    @Override
    public int getEventKeyMods() {
      return 0;
    }

    @Override
    public int getEventCodepoint() {
      return 0;
    }

    @Override
    public boolean isRepeatEvent() {
      return false;
    }

    @Override
    public boolean isKeyDown(int keyCode) {
      return false;
    }

    @Override
    public void pollMouse() {}

    @Override
    public boolean nextMouseEvent() {
      if (remainingMouseEvents > 0) {
        remainingMouseEvents--;
        return true;
      }
      return false;
    }

    @Override
    public int getEventButton() {
      return -1;
    }

    @Override
    public boolean getEventButtonState() {
      return false;
    }

    @Override
    public int getEventDWheel() {
      return 0;
    }

    @Override
    public int getEventDWheelX() {
      return 0;
    }

    @Override
    public int getEventX() {
      return 0;
    }

    @Override
    public int getEventY() {
      return 0;
    }

    @Override
    public int getMouseX() {
      return 0;
    }

    @Override
    public int getMouseY() {
      return 0;
    }

    @Override
    public boolean isButtonDown(int button) {
      return false;
    }

    @Override
    public void setCursorPosition(int x, int y) {}

    @Override
    public void setGrabbed(boolean grabbed) {}

    @Override
    public boolean isGrabbed() {
      return false;
    }

    @Override
    public void setNativeCursor(@Nullable Long cursor) {}

    @Override
    public void setCursorVisible(boolean visible) {}

    @Override
    public void close() {}
  }

  @Test
  void testOnFocusLostClearsKeysModifiersActionsButtonsAndQueuedEvents() {
    var window = new FakeWindow();
    var provider = new FakeInputProvider();
    var inputManager = new InputManager();
    var localInput = new LocalInput(window, provider, inputManager, () -> {}, null);
    AtomicInteger focusLostCalls = new AtomicInteger();
    localInput.setFocusLostCallback(focusLostCalls::incrementAndGet);

    localInput.setKeys(Key.UP, true, Set.of(Modifier.SHIFT, Modifier.CONTROL, Modifier.ALT, Modifier.META));
    inputManager.updateState(new KeyboardEvent(Key.UP, 0, Set.of(), 1), true);
    assertTrue(localInput.getPointerInput().recordMousePress(MouseButton.LEFT));

    assertTrue(localInput.isKeyDown(Key.UP));
    assertTrue(localInput.isShiftDownCurrently());
    assertTrue(localInput.isControlDownCurrently());
    assertTrue(localInput.isAltDownCurrently());
    assertTrue(localInput.isSuperDownCurrently());
    assertTrue(inputManager.isActive(GameAction.CAMERA_PAN_UP));
    assertTrue(localInput.getPointerInput().hasPressedButtons());
    assertTrue(localInput.getPointerInput().hasDragButton());

    localInput.onFocusLost();

    assertEquals(1, focusLostCalls.get());
    assertFalse(localInput.isKeyDown(Key.UP));
    assertFalse(localInput.isShiftDownCurrently());
    assertFalse(localInput.isControlDownCurrently());
    assertFalse(localInput.isAltDownCurrently());
    assertFalse(localInput.isSuperDownCurrently());
    assertFalse(inputManager.isActive(GameAction.CAMERA_PAN_UP));
    assertFalse(localInput.getPointerInput().hasPressedButtons());
    assertFalse(localInput.getPointerInput().hasDragButton());
    assertFalse(provider.nextKeyboardEvent());
    assertFalse(provider.nextMouseEvent());
  }
}
