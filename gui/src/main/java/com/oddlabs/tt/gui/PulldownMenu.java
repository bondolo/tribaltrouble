package com.oddlabs.tt.gui;

import com.oddlabs.tt.engine.render.GUIRenderer;
import com.oddlabs.tt.engine.render.ModeIconQuads;
import com.oddlabs.tt.gui.event.ItemChosenListener;
import com.oddlabs.tt.input.GameAction;
import com.oddlabs.tt.input.InputEvent;
import com.oddlabs.tt.input.InputPhase;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import org.jspecify.annotations.Nullable;

/// Dropdown menu containing selectable list items with viewport-aware height capping and vertical scrolling.
public final class PulldownMenu<T> extends Group implements Scrollable {
  private final class ItemViewport extends GUIObject implements Clipped {
    ItemViewport() {
      setCanFocus(true);
    }

    @Override
    protected Skin getSkin() {
      return skin;
    }
  }

  private final Set<ItemChosenListener<T>> chosen_listeners = new CopyOnWriteArraySet<>();
  private final List<PulldownItem<T>> items = new ArrayList<>();
  private final ItemViewport itemViewport = new ItemViewport();
  private final ScrollBar scrollBar;
  private int chosen_item_index = -1;
  private int requestedWidth = 0;
  private int itemWidth = 0;
  private int contentHeight = 0;
  private int maxMenuHeight = 0;
  private int offsetY = 0;
  private boolean scrollable = false;
  private PulldownLayout.HighlightSource highlightSource = PulldownLayout.HighlightSource.POINTER;
  private @Nullable GUIObject returnFocusTarget = null;

  public PulldownMenu(GUIRoot guiRoot) {
    super(guiRoot);
    setCanFocus(true);
    setFocusCycle(true);
    scrollBar = new ScrollBar(guiRoot, 0, this);
    scrollBar.setTabStop(false);
    addChild(itemViewport);
  }

  public Optional<PulldownItem<T>> getItem(int index) {
    return index >= 0 && index < items.size() ? Optional.of(items.get(index)) : Optional.empty();
  }

  public int getSize() {
    return items.size();
  }

  boolean hasHoveredItem() {
    for (int i = 0; i < items.size(); i++) {
      if (items.get(i).isHovered()) {
        return true;
      }
    }
    return false;
  }

  boolean hasActiveItem() {
    for (int i = 0; i < items.size(); i++) {
      if (items.get(i).isActive()) {
        return true;
      }
    }
    return false;
  }

  @Override
  protected void renderGeometry(GUIRenderer renderer) {
    var pulldownData = skin.getPulldownData();
    boolean bottomHighlighted = false;
    boolean topHighlighted = false;
    int viewportHeight = itemViewport.getHeight();
    if (!isDisabled()) {
      for (PulldownItem<T> item : items) {
        if (!item.isHighlighted()) {
          continue;
        }
        if (item.getY() <= 0 && item.getY() + item.getHeight() > 0) {
          bottomHighlighted = true;
        }
        if (item.getY() < viewportHeight && item.getY() + item.getHeight() >= viewportHeight) {
          topHighlighted = true;
        }
      }
    }

    ModeIconQuads.Mode botMode =
        isDisabled()
            ? ModeIconQuads.Mode.DISABLED
            : bottomHighlighted ? ModeIconQuads.Mode.ACTIVE : ModeIconQuads.Mode.NORMAL;

    // Render bottom edge
    Horizontal bot = pulldownData.pulldownBottom();
    bot.render(renderer, 0, 0, itemWidth, botMode);

    ModeIconQuads.Mode topMode =
        isDisabled()
            ? ModeIconQuads.Mode.DISABLED
            : topHighlighted ? ModeIconQuads.Mode.ACTIVE : ModeIconQuads.Mode.NORMAL;

    // Render top edge
    Horizontal top = pulldownData.pulldownTop();
    top.render(renderer, 0, getHeight() - top.getHeight(), itemWidth, topMode);
  }

  public void addItem(PulldownItem<T> item) {
    items.add(item);
    itemViewport.addChild(item);
    item.setMenu(this);
    layoutMenu();
  }

  public void clear() {
    for (PulldownItem<T> item : items) {
      item.setMenu(null);
    }
    items.clear();
    itemViewport.clearChildren();
    chosen_item_index = -1;
    offsetY = 0;
    layoutMenu();
  }

  @Override
  public PulldownMenu<T> setDim(int width, int height) {
    requestedWidth = Math.max(0, width);
    layoutMenu();
    return this;
  }

  private void layoutMenu() {
    var pulldownData = skin.getPulldownData();
    Box itemBox = pulldownData.pulldownItem();
    int maxTextWidth = 0;
    int totalContentHeight = 0;
    for (PulldownItem<T> item : items) {
      if (item.getTextWidth() > maxTextWidth) {
        maxTextWidth = item.getTextWidth();
      }
      totalContentHeight += itemHeight(itemBox, item);
    }
    int naturalItemWidth = itemBox.getLeftOffset() + maxTextWidth + itemBox.getRightOffset();
    Horizontal bot = pulldownData.pulldownBottom();
    Horizontal top = pulldownData.pulldownTop();
    PulldownLayout.Bounds bounds =
        PulldownLayout.compute(
            requestedWidth,
            naturalItemWidth,
            totalContentHeight,
            bot.getHeight(),
            top.getHeight(),
            scrollBar.getWidth(),
            maxMenuHeight);

    itemWidth = bounds.itemWidth();
    contentHeight = bounds.contentHeight();
    scrollable = bounds.scrollable();

    itemViewport.setDim(itemWidth, bounds.viewportHeight());
    itemViewport.setPos(0, bot.getHeight());
    offsetY = PulldownLayout.clampOffset(offsetY, contentHeight, bounds.viewportHeight());
    layoutItems();

    if (scrollable) {
      scrollBar.setDim(scrollBar.getWidth(), bounds.menuHeight());
      scrollBar.setPos(itemWidth, 0);
      if (scrollBar.getParent() != this) {
        addChild(scrollBar);
      }
      scrollBar.update();
    } else if (scrollBar.getParent() == this) {
      scrollBar.remove();
    }
    super.setDim(bounds.menuWidth(), bounds.menuHeight());
  }

  private void layoutItems() {
    Box itemBox = skin.getPulldownData().pulldownItem();
    int y = itemViewport.getHeight() + offsetY;
    for (PulldownItem<T> item : items) {
      int h = itemHeight(itemBox, item);
      y -= h;
      item.setDim(itemWidth, h);
      item.setPos(0, y);
    }
  }

  private static int itemHeight(Box itemBox, PulldownItem<?> item) {
    return itemBox.getBottomOffset() + item.getTextHeight() + itemBox.getTopOffset();
  }

  void capToViewport(int viewportHeight) {
    maxMenuHeight = Math.max(0, viewportHeight);
    layoutMenu();
    if (chosen_item_index >= 0 && chosen_item_index < items.size()) {
      scrollItemIntoView(chosen_item_index);
    }
  }

  int getItemYInMenu(@Nullable PulldownItem<T> item) {
    return item != null ? itemViewport.getY() + item.getY() : 0;
  }

  PulldownLayout.HighlightSource getHighlightSource() {
    return highlightSource;
  }

  void onPointerMoved() {
    highlightSource = PulldownLayout.HighlightSource.POINTER;
  }

  @Override
  protected void displayChangedNotify(int width, int height) {
    if (getParent() != null) {
      GUIRoot root = getGUIRoot();
      capToViewport(root.getHeight());
      int maxX = Math.max(0, root.getWidth() - getWidth());
      int maxY = Math.max(0, root.getHeight() - getHeight());
      setPos(Math.clamp(getX(), 0, maxX), Math.clamp(getY(), 0, maxY));
    }
  }

  public Optional<PulldownItem<T>> getChosenItem() {
    return chosen_item_index >= 0 && chosen_item_index < items.size()
        ? Optional.of(items.get(chosen_item_index))
        : Optional.empty();
  }

  boolean isItemChosen(PulldownItem<T> item) {
    return chosen_item_index >= 0 && chosen_item_index < items.size() && items.get(chosen_item_index) == item;
  }

  public int getChosenItemIndex() {
    return chosen_item_index;
  }

  /// Selects the item at `index` (or `-1` to clear) and notifies chosen listeners.
  public void chooseItem(int index) {
    chosen_item_index = index;
    itemChosenAll();
  }

  /// Selects `item` (or `null` to clear) and notifies chosen listeners.
  public void chooseItem(@Nullable PulldownItem<T> item) {
    chooseItem(item != null ? items.indexOf(item) : -1);
  }

  @Override
  public void setFocus(FocusDirection direction) {
    if (chosen_item_index >= 0 && chosen_item_index < items.size()) {
      scrollItemIntoView(chosen_item_index);
      items.get(chosen_item_index).setFocus(direction);
      return;
    }
    int firstEnabled = findEdgeEnabledItem(true);
    if (firstEnabled >= 0) {
      scrollItemIntoView(firstEnabled);
      items.get(firstEnabled).setFocus(direction);
      return;
    }
    super.setFocus(direction);
  }

  void setReturnFocusTarget(@Nullable GUIObject target) {
    this.returnFocusTarget = target;
  }

  @Override
  protected void doRemove() {
    super.doRemove();
    returnFocusTarget = null;
    highlightSource = PulldownLayout.HighlightSource.POINTER;
    if (maxMenuHeight != 0) {
      maxMenuHeight = 0;
      layoutMenu();
    }
  }

  @Override
  protected void focusNotify(boolean focus) {
    if (!focus) {
      remove();
    }
  }

  @Override
  protected void mouseScrolled(int amount) {
    highlightSource = PulldownLayout.HighlightSource.POINTER;
    int delta = PulldownLayout.wheelDelta(amount, getStepHeight(), itemViewport.getHeight());
    if (delta != 0) {
      setOffsetY(offsetY + delta);
    }
  }

  @Override
  public void setOffsetY(int new_offset) {
    int clamped = PulldownLayout.clampOffset(new_offset, contentHeight, itemViewport.getHeight());
    if (clamped != offsetY) {
      offsetY = clamped;
      layoutItems();
    }
    if (scrollable) {
      scrollBar.update();
    }
  }

  @Override
  public int getOffsetY() {
    return offsetY;
  }

  @Override
  public int getStepHeight() {
    var pulldownData = skin.getPulldownData();
    Box itemBox = pulldownData.pulldownItem();
    if (!items.isEmpty()) {
      return itemHeight(itemBox, items.getFirst());
    }
    return itemBox.getBottomOffset() + pulldownData.font().getHeight() + itemBox.getTopOffset();
  }

  @Override
  public void jumpPage(boolean up) {
    int page = Math.max(getStepHeight(), itemViewport.getHeight());
    setOffsetY(up ? offsetY - page : offsetY + page);
  }

  @Override
  public float getScrollBarRatio() {
    return PulldownLayout.scrollBarRatio(contentHeight, itemViewport.getHeight());
  }

  @Override
  public float getScrollBarOffset() {
    return PulldownLayout.scrollBarOffset(offsetY, contentHeight, itemViewport.getHeight());
  }

  @Override
  public void setScrollBarOffset(float offset) {
    setOffsetY(PulldownLayout.offsetFromScrollBar(offset, contentHeight, itemViewport.getHeight()));
  }

  private void scrollItemIntoView(int index) {
    if (index < 0 || index >= items.size()) {
      return;
    }
    Box itemBox = skin.getPulldownData().pulldownItem();
    int itemTopFromTop = 0;
    for (int i = 0; i < index; i++) {
      itemTopFromTop += itemHeight(itemBox, items.get(i));
    }
    int targetHeight = itemHeight(itemBox, items.get(index));
    setOffsetY(
        PulldownLayout.ensureRangeVisible(
            offsetY, itemTopFromTop, targetHeight, contentHeight, itemViewport.getHeight()));
  }

  private int getFocusedItemIndex() {
    for (int i = 0; i < items.size(); i++) {
      if (items.get(i).isActive()) {
        return i;
      }
    }
    return chosen_item_index >= 0 && chosen_item_index < items.size() ? chosen_item_index : -1;
  }

  private int findEdgeEnabledItem(boolean first) {
    if (first) {
      for (int i = 0; i < items.size(); i++) {
        if (!items.get(i).isDisabled()) {
          return i;
        }
      }
    } else {
      for (int i = items.size() - 1; i >= 0; i--) {
        if (!items.get(i).isDisabled()) {
          return i;
        }
      }
    }
    return -1;
  }

  private void focusItemRelative(int delta) {
    if (items.isEmpty()) {
      return;
    }
    int size = items.size();
    int current = getFocusedItemIndex();
    int start = current >= 0 ? current : (delta > 0 ? -1 : 0);
    for (int step = 1; step <= size; step++) {
      int candidate = Math.floorMod(start + delta * step, size);
      if (!items.get(candidate).isDisabled()) {
        focusItemAt(candidate);
        return;
      }
    }
  }

  private void focusEdgeItem(boolean first) {
    int index = findEdgeEnabledItem(first);
    if (index >= 0) {
      focusItemAt(index);
    }
  }

  private void focusPageItem(boolean up) {
    if (items.isEmpty()) {
      return;
    }
    int stepHeight = Math.max(1, getStepHeight());
    int pageSteps = Math.max(1, itemViewport.getHeight() / stepHeight);
    int current = getFocusedItemIndex();
    int base = current >= 0 ? current : (up ? items.size() - 1 : 0);
    int target = Math.clamp(up ? base - pageSteps : base + pageSteps, 0, items.size() - 1);
    int dir = up ? -1 : 1;
    for (int i = target; i >= 0 && i < items.size(); i += dir) {
      if (!items.get(i).isDisabled()) {
        focusItemAt(i);
        return;
      }
    }
    focusEdgeItem(up);
  }

  private void focusItemAt(int index) {
    highlightSource = PulldownLayout.HighlightSource.KEYBOARD;
    scrollItemIntoView(index);
    items.get(index).setFocus();
  }

  @Override
  protected void handleInput(InputEvent event) {
    if (event.getPhase() == InputPhase.PRESSED || event.getPhase() == InputPhase.REPEAT) {
      if (event.consumeAction(GameAction.UI_NAV_UP)) {
        focusItemRelative(-1);
        event.consume();
        return;
      }
      if (event.consumeAction(GameAction.UI_NAV_DOWN)) {
        focusItemRelative(1);
        event.consume();
        return;
      }
      if (event.consumeAction(GameAction.UI_NAV_HOME)) {
        focusEdgeItem(true);
        event.consume();
        return;
      }
      if (event.consumeAction(GameAction.UI_NAV_END)) {
        focusEdgeItem(false);
        event.consume();
        return;
      }
      if (event.consumeAction(GameAction.UI_NAV_PAGE_UP)) {
        focusPageItem(true);
        event.consume();
        return;
      }
      if (event.consumeAction(GameAction.UI_NAV_PAGE_DOWN)) {
        focusPageItem(false);
        event.consume();
        return;
      }
      if (event.consumeAction(GameAction.UI_CANCEL)) {
        GUIObject target = returnFocusTarget;
        remove();
        if (target != null) {
          target.setFocus();
        }
        event.consume();
        return;
      }
    }
    super.handleInput(event);
  }

  // Sending click on to appropriate item when PulldownButton has been pressed and released on an item
  void clickItem(MouseButton button, int x, int y, int clicks) {
    clickItemExcept(button, x, y, clicks, null);
  }

  void clickItemExcept(MouseButton button, int x, int y, int clicks, @Nullable PulldownItem<T> except) {
    for (PulldownItem<T> item : items) {
      if (item != except && item.isHovered()) {
        item.mouseClickedAll(button, x, y, clicks);
      }
    }
  }

  public void itemChosenAll() {
    for (ItemChosenListener<T> listener : chosen_listeners) {
      listener.itemChosen(this, chosen_item_index);
    }
  }

  public void addItemChosenListener(ItemChosenListener<T> listener) {
    chosen_listeners.add(listener);
  }

  public void removeItemChosenListener(ItemChosenListener<T> listener) {
    chosen_listeners.remove(listener);
  }
}
