package com.oddlabs.tt.gui;

import com.oddlabs.tt.engine.render.FramePacer;
import com.oddlabs.tt.input.ExtendedMouseButton;
import com.oddlabs.tt.input.InputManager;
import com.oddlabs.tt.input.InputProvider;
import com.oddlabs.tt.input.Key;
import com.oddlabs.tt.input.LWJGL3InputProvider;
import com.oddlabs.tt.input.Modifier;
import com.oddlabs.tt.window.LWJGL3Window;
import com.oddlabs.tt.window.Window;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// Coordinates keyboard and pointer input for the local user.
public final class LocalInput implements AutoCloseable {
  private static final Logger logger = Logger.getLogger(LocalInput.class.getName());

  private int mouse_x;
  private int mouse_y;

  private final Window window;
  private final InputProvider<?> inputProvider;
  private final InputManager inputManager;
  private final Runnable shutdownAction;
  private final KeyboardInput keyboardInput;
  private final PointerInput pointerInput;

  private final Set<Key> keys = EnumSet.noneOf(Key.class);
  private final Set<Modifier> global_modifiers = EnumSet.noneOf(Modifier.class);
  private @Nullable Runnable focusLostCallback;

  public LocalInput(
      Window lwjglWindow, InputManager inputManager, Runnable shutdownAction, @Nullable FramePacer framePacer) {
    this(lwjglWindow, createInputProvider(lwjglWindow), inputManager, shutdownAction, framePacer);
    LWJGL3InputProvider provider = (LWJGL3InputProvider) this.inputProvider;
    provider.setFocusGainedCallback(this.pointerInput::reapplyCursor);
    provider.setFocusLostCallback(this::onFocusLost);
  }

  LocalInput(
      Window window,
      InputProvider<?> inputProvider,
      InputManager inputManager,
      Runnable shutdownAction,
      @Nullable FramePacer framePacer) {
    this.window = window;
    this.inputProvider = inputProvider;
    this.inputManager = inputManager;
    this.shutdownAction = shutdownAction;
    this.keyboardInput = new KeyboardInput(framePacer);
    this.pointerInput = new PointerInput(inputProvider, this);
  }

  private static LWJGL3InputProvider createInputProvider(Window lwjglWindow) {
    if (lwjglWindow instanceof LWJGL3Window win) {
      return new LWJGL3InputProvider(win);
    }
    throw new IllegalStateException("Window is not LWJGL3Window");
  }

  public void shutdown() {
    shutdownAction.run();
  }

  public void setResizedCallback(@Nullable BiConsumer<Integer, Integer> callback) {
    if (inputProvider instanceof LWJGL3InputProvider provider) {
      provider.setResizedCallback(callback);
    }
  }

  public void setFocusLostCallback(@Nullable Runnable callback) {
    this.focusLostCallback = callback;
  }

  public Window getWindow() {
    return window;
  }

  public void poll(GUIRoot root) {
    if (!window.isActive()) {
      return;
    }
    pointerInput.poll(root);
    keyboardInput.poll(inputProvider, this, root);
  }

  public void setKeys(Key key, boolean state, Set<Modifier> modifiers) {
    if (state) keys.add(key);
    else keys.remove(key);
    global_modifiers.clear();
    global_modifiers.addAll(modifiers);
  }

  public void mouseDragged(GUIRoot gui_root, MouseButton button, short x, short y) {
    mouse_x = x;
    mouse_y = y;
    gui_root.getInputState().mouseDragged(button, x, y);
  }

  public void mouseReleased(GUIRoot gui_root, MouseButton button) {
    gui_root.getInputState().mouseReleased(button);
  }

  public void extendedMousePressed(GUIRoot gui_root, ExtendedMouseButton button) {
    gui_root.getInputState().extendedMousePressed(button);
  }

  public void extendedMouseReleased(GUIRoot gui_root, ExtendedMouseButton button) {
    gui_root.getInputState().extendedMouseReleased(button);
  }

  public void mousePressed(GUIRoot gui_root, MouseButton button) {
    gui_root.getInputState().mousePressed(button);
  }

  public void mouseScrolled(GUIRoot gui_root, int dz) {
    gui_root.getInputState().mouseScrolled(dz);
  }

  public void mouseScrolledHorizontally(GUIRoot gui_root, int dx) {
    gui_root.getInputState().mouseScrolledHorizontally(dx);
  }

  public void mouseMoved(GUIRoot gui_root, short x, short y) {
    mouse_x = x;
    mouse_y = y;
    gui_root.getInputState().mouseMoved(x, y);
  }

  public boolean isShiftDownCurrently() {
    return global_modifiers.contains(Modifier.SHIFT);
  }

  public boolean isControlDownCurrently() {
    return global_modifiers.contains(Modifier.CONTROL);
  }

  public boolean isAltDownCurrently() {
    return global_modifiers.contains(Modifier.ALT);
  }

  public boolean isSuperDownCurrently() {
    return global_modifiers.contains(Modifier.META);
  }

  public void resetKeys() {
    keyboardInput.reset(inputProvider);
    inputManager.reset();
    keys.clear();
  }

  public boolean isKeyDown(Key key) {
    return keys.contains(key);
  }

  public void resetKeyboard() {
    resetKeys();
    global_modifiers.clear();
  }

  void onFocusLost() {
    resetKeyboard();
    pointerInput.clearButtonState();
    if (focusLostCallback != null) {
      focusLostCallback.run();
    }
  }

  public int getMouseY() {
    return mouse_y;
  }

  public int getMouseX() {
    return mouse_x;
  }

  void setMousePosition(int x, int y) {
    this.mouse_x = x;
    this.mouse_y = y;
  }

  public void init() {
    if (inputProvider instanceof LWJGL3InputProvider lwjgl3InputProvider) {
      lwjgl3InputProvider.initCallbacks();
    }
    pointerInput.loadCursors(window.getPixelDensity());
    mouse_x = inputProvider.getMouseX();
    mouse_y = inputProvider.getMouseY();
  }

  @Override
  public void close() {
    inputProvider.close();
  }

  public <T> InputProvider<T> getInputProvider() {
    //noinspection unchecked
    return (InputProvider<T>) inputProvider;
  }

  public InputManager getInputManager() {
    return inputManager;
  }

  public KeyboardInput getKeyboardInput() {
    return keyboardInput;
  }

  public PointerInput getPointerInput() {
    return pointerInput;
  }
}
