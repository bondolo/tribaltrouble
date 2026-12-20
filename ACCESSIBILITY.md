# Accessibility

## Commitment

Tribal Trouble is committed to providing an inclusive and accessible real-time strategy experience for all players, contributors, and maintainers. We believe gaming and open-source collaboration should be welcoming to individuals of diverse abilities, and we actively work to identify and eliminate barriers across our user interface, rendering pipeline, controls, and documentation.

Where applicable to our graphical user interface and documentation, our accessibility goals are informed by the [Web Content Accessibility Guidelines (WCAG) 2.2 Level AA](https://www.w3.org/WAI/standards-guidelines/wcag/) principles: Perceivable, Operable, Understandable, and Robust. This is not a claim of WCAG conformance.

---

## Supported Environments & Accessibility Features

Tribal Trouble runs across modern desktop operating systems (macOS, Linux, and Windows) using an OpenGL 4.1 Core Profile engine. The game provides a dedicated **Accessibility** options panel alongside modular graphics, sound, and control configurations.

### Where to Find Settings

Open the **Options** menu and select the relevant panel:

* **Accessibility**: Contrast, color filters, player colors, and team overlay.
* **General**: Camera pitch inversion, aggressive units, map-mode and tooltip delays, and game speed.
* **Graphics**: Interface scaling.
* **Keyboard**: Key bindings.
* **Language**: Available language choices.
* **Sound**: Music, sound-effects, Speakers / Headphones (HRTF) output, and visual sound-emoji settings.

### Visual & Contrast Customization
* **High-Contrast Mode**: Adjusts contrast in the rendered 3D game scene. 2D menus and HUD elements render post-composite and are intentionally unaffected.
* **Granular Contrast Controls**: Sliders allowing players to independently tune:
  * *Contrast Intensity* (up to 2.0x enhancement)
  * *Brightness Offset* (shadow and highlight compensation)
  * *Clarity* (mid-tone sharpening for element legibility)
* **Color Inversion**: Available when High-Contrast Mode is enabled. Optionally inverts colors in the rendered 3D game scene while using the render mask to protect team-colored units from inverting; 2D menus and HUD elements remain unaffected.

### Color Vision Deficiency (CVD) Support
* **Real-Time CVD Correction Filters**: Dedicated shader-driven correction modes tailored for:
  * **Protanopia** (red-weak/blind)
  * **Deuteranopia** (green-weak/blind)
  * **Tritanopia** (blue-weak/blind)
* **Adjustable Filter Intensity**: Fine-tune correction strength. The effective correction reaches its maximum before the slider's endpoint, so the remaining range adds no further effect.
* **Custom Player Colors & Team Overlay**: Choose player colors and enable a team-color overlay to make ownership easier to identify.

### Interface Scaling & Layout
* **UI Scaling**: Change the overall interface scale, which can make text, buttons, and status icons larger. Layout behavior can vary between screens.

### Controls & Input Flexibility
* **Fully Rebindable Keyboard Controls**: Comprehensive key-binding menu allowing reassignment of camera movement, unit commands, construction menus, selection shortcuts, and chat toggles.

### Other Options
* **Camera Pitch Inversion**: Invert camera pitch from the General options.
* **Aggressive Units**: Toggle default aggressive unit stance from General options or via `Ctrl+A`.
* **Map Mode & Tooltip Delays**: Adjust how long it takes for map modes and tooltips to appear.
* **Game Speed**: Choose a slower pace or pause during gameplay (also adjustable in-game with `+` / `-`).
* **Language**: Select an available game language.

### Audio Accompaniments & Feedback
* **Visual Sound Emojis**: Show visual indicators over some in-game sound sources. They are not chat alerts and do not replace in-game audio.
* **Audio Output (`Speakers` / `Headphones` HRTF)**: Switch between speaker output and headphone HRTF spatialization in the Sound panel when supported by the system.
* **Music & Sound Effects**: Toggle and adjust music and sound-effects volumes separately. There is no separate master-volume control.

---

## Known Barriers

As a classic 3D real-time strategy game modernized on a custom hardware-accelerated OpenGL engine, several accessibility barriers currently exist:

1. **Native Assistive Technology Integration**:
   * Menus, HUD elements, and chat forms are rendered on a custom OpenGL canvas and do not currently expose semantic accessibility trees to platform screen readers (such as Apple VoiceOver, Windows Narrator, NVDA, or Orca).
2. **Dynamic 3D Battlefield Narration**:
   * Fast-paced real-time tactical combat (unit pathfinding, projectile trajectories, landscape alterations) currently lacks automated text-to-speech or descriptive audio narration.
3. **Screen Magnifier Cursor Tracking**:
   * Compatibility with full-screen magnifier software has not been verified. Hardware mouse capture during tactical edge-scrolling may interfere with magnifier cursor tracking.
4. **Mouse Dependency in 3D Gameplay**:
   * Menus support keyboard navigation and key bindings are rebindable, but selecting and commanding units on the 3D battlefield still requires a pointing device (no gamepad or keyboard-only cursor is available yet).
5. **Dropdown Overflow at High UI Scales**:
   * `PulldownMenu` does not yet cap height or scroll when enlarged interface scales exceed the viewport height.
6. **Mono & Dynamic-Range Audio**:
   * No mono downmix (for single-sided hearing) or dynamic range compression ("Night Mode" audio) is available yet.

The feature list above was checked against the current game options and source. This page is an overview, not a complete accessibility audit; settings have not been tested on every screen or with every assistive technology.

---

## Code-Specific References

For contributors changing these options, implementation entry points include [`AccessibilityPanel.java`](client/src/main/java/com/oddlabs/tt/client/settings/AccessibilityPanel.java), [`AccessibilitySettings.java`](engine/src/main/java/com/oddlabs/tt/engine/settings/AccessibilitySettings.java), [`PostProcessShader.java`](engine/src/main/java/com/oddlabs/tt/engine/render/PostProcessShader.java), [`SoundPanel.java`](client/src/main/java/com/oddlabs/tt/client/settings/SoundPanel.java), [`GraphicsPanel.java`](client/src/main/java/com/oddlabs/tt/client/settings/GraphicsPanel.java), [`GeneralPanel.java`](client/src/main/java/com/oddlabs/tt/client/settings/GeneralPanel.java), and [`KeyBindingPanel.java`](client/src/main/java/com/oddlabs/tt/client/settings/KeyBindingPanel.java).

---

## Contributor Expectations

These expectations guide accessibility-related changes; they are not a statement that every existing screen or feature currently meets them.

* **Keep important information perceivable in more than one way.** Do not make ownership, status, or an action depend on color alone; pair color with a shape, icon, text, or another clear visual distinction where appropriate.
* **Make interface controls operable and understandable.** New or changed controls should be reachable and usable with the keyboard, show a clear focus state, and have descriptive labels or tooltips.
* **Check contrast and scaling.** Review text and interactive controls against their backgrounds, and check layouts, text clipping, and clickable areas at larger interface scales as well as the default scale.
* **Exercise relevant options.** Where applicable, check changes with keyboard navigation and the available contrast, inversion, color-filter, and interface-scale settings. Note any screens or combinations that were not tested.
* **Describe support accurately.** Do not claim assistive-technology compatibility or broad screen coverage without verification; document known limitations and report accessibility barriers through the project's issue tracker.

---

## Reporting Accessibility Issues

We actively welcome feedback and bug reports from players and contributors who experience barriers while playing or developing Tribal Trouble.

If you encounter an accessibility barrier or would like to request an accessibility enhancement:

1. **Open an Issue**: Visit our [GitHub Issue Tracker](https://github.com/bondolo/tribaltrouble/issues).
2. **Apply the Label**: Tag the issue with the `accessibility` label (or mention "Accessibility" in the title).
3. **Include Details**:
   * Game version, operating system, and the screen or gameplay situation affected.
   * Steps to reproduce the barrier and any relevant accessibility settings or input devices.
   * Screenshots or a suggested solution, if you wish.
   * You do not need to share a diagnosis or other medical information.

---

## Ownership & Maintenance

This accessibility policy is maintained by the Tribal Trouble open-source contributors and project maintainers. We embrace the principle of **"Nothing about us without us"** and strive to continually evolve the game's accessibility through direct community collaboration. See [README.md](README.md) for project overview and build instructions.
