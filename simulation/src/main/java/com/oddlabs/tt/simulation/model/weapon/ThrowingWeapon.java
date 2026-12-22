package com.oddlabs.tt.simulation.model.weapon;

import com.oddlabs.tt.base.animation.Animated;
import com.oddlabs.tt.base.event.StateChecksum;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.simulation.model.AttackScanFilter;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.WeaponTier;
import com.oddlabs.tt.simulation.player.Player;
import java.util.List;

/// Base {@link Model} class for all projectile weapons that are thrown through the world.
public abstract sealed class ThrowingWeapon extends Model implements Animated
    permits RotatingThrowingWeapon, DirectedThrowingWeapon {
  private final ThrowingWeaponSpec spec;
  private final float flightMetersPerSecond;
  private final boolean hit;
  private final Unit src;

  // Mutable because rubber weapons bounce and change targets.
  private Selectable<?> target;
  private boolean bouncing;

  private float start_x;
  private float start_y;
  private final float start_z;
  private float end_x;
  private float end_y;
  private float dest_z;
  private float dir_x;
  private float dir_y;
  private float time_limit;
  private float time;

  ThrowingWeapon(boolean hit, Unit src, Selectable<?> target, ThrowingWeaponSpec spec) {
    super(src.getOwner().getWorld());
    this.spec = spec;
    this.flightMetersPerSecond = src.getRules().weaponTier(spec.tier()).flightMetersPerSecond();
    this.src = src;
    this.hit = hit;

    float x;
    float y;
    if (AppConfig.LEGACY_DETERMINISTIC) {
      float legacyOffsetX = 1.316f;
      float legacyOffsetY = -.347f;
      float legacyOffsetZ = 1.382f;
      x = src.getPositionX() + legacyOffsetX * src.getDirectionX() - legacyOffsetY * src.getDirectionY();
      y = src.getPositionY() + legacyOffsetX * src.getDirectionY() - legacyOffsetY * src.getDirectionX();
      start_z = src.getPositionZ() + legacyOffsetZ + src.getMountOffset();
    } else {
      x = src.getPositionX() + spec.offsetX() * src.getDirectionX() - spec.offsetY() * src.getDirectionY();
      y = src.getPositionY() + spec.offsetX() * src.getDirectionY() + spec.offsetY() * src.getDirectionX();
      start_z = src.getPositionZ() + spec.offsetZ();
    }

    setPosition(x, y, start_z);

    setTarget(target);

    register();

    getWorld().getAnimationManagerGameTime().registerAnimation(this);

    if (AppConfig.LEGACY_DETERMINISTIC) {
      getWorld().getRandom().nextFloat();
    }

    // stats
    src.getOwner().weaponThrown();
  }

  public final Unit getSrc() {
    return src;
  }

  private static final List<FixedBounds> BOUNDS = List.of(new FixedBounds(-2.5f, 2.5f, -2.5f, 2.5f, -2.5f, 15f));

  public final WeaponTier getWeaponTier() {
    return spec.tier();
  }

  @Override
  protected List<FixedBounds> getLocalBounds() {
    return BOUNDS;
  }

  @Override
  public String toString() {
    return "ThrowingWeapon: start_x = "
        + start_x
        + " | start_y = "
        + start_y
        + " | end_x = "
        + end_x
        + " | end_y = "
        + end_y
        + " | target = "
        + target
        + "  "
        + super.toString();
  }

  private void setTarget(Selectable<?> target) {
    this.target = target;
    updateDirection();
    calcNumUpdates();
  }

  private void calcNumUpdates() {
    start_x = getPositionX();
    start_y = getPositionY();
    updateTarget();
    float dx = end_x - start_x;
    float dy = end_y - start_y;
    float len = AppConfig.LEGACY_DETERMINISTIC ? (float) Math.sqrt(dx * dx + dy * dy) : (float) Math.hypot(dx, dy);
    time_limit = len / getMetersPerSecond();
    time = 0;
  }

  public final float getMetersPerSecond() {
    BounceSpec bounce = spec.bounce();
    if (bouncing && bounce != null && bounce.bouncingMetersPerSecond() != null) {
      return bounce.bouncingMetersPerSecond();
    }
    return flightMetersPerSecond;
  }

  private void updateTarget() {
    end_x = target.getPositionX();
    end_y = target.getPositionY();
    dest_z = getWorld().getHeightMap().getNearestHeight(end_x, end_y) + target.getHitOffsetZ();
  }

  private void updateDirection() {
    float dx = target.getPositionX() - getPositionX();
    float dy = target.getPositionY() - getPositionY();
    float len;
    if (AppConfig.LEGACY_DETERMINISTIC) {
      len = (float) Math.sqrt(dx * dx + dy * dy);
      if (len < .01f) {
        len = .01f;
      }
    } else {
      len = (float) Math.max(Math.hypot(dx, dy), .01);
    }
    float len_inv = 1f / len;
    dir_x = dx * len_inv;
    dir_y = dy * len_inv;
    setDirection(dir_x, dir_y);
  }

  @Override
  public final void updateChecksum(StateChecksum checksum) {
    checksum.update(time);
  }

  @Override
  public void animate(float dt) {
    if (time >= time_limit) {
      hitTarget(hit, getSrc().getOwner(), target);
      return;
    }

    if (hit) {
      updateTarget();
    }
    time += dt;
    float progress = time / time_limit;

    float x;
    float y;
    if (progress < 1f) {
      x = start_x + (end_x - start_x) * progress;
      y = start_y + (end_y - start_y) * progress;
    } else {
      x = end_x;
      y = end_y;
    }

    float z = start_z + (dest_z - start_z) * Math.min(progress, 1f);
    setPosition(x, y, z);
  }

  @Override
  public void remove() {
    super.remove();
    getWorld().getAnimationManagerGameTime().removeAnimation(this);
  }

  private void hitTarget(boolean hit, Player owner, Selectable<?> target) {
    BounceSpec bounce = spec.bounce();
    if (bounce != null) {
      if (hit) damageTarget(target);
      AttackScanFilter filter = new AttackScanFilter(owner, bounce.scanRadius());
      owner.getWorld().getUnitGrid().scan(filter, target.getGridX(), target.getGridY());
      Selectable<?> nextTarget = filter.removeTarget();
      if (nextTarget != null && owner.getWorld().getRandom().nextFloat() > 1f - bounce.bounceChance()) {
        bouncing = true;
        setTarget(nextTarget);
        return;
      }
      // Preserve legacy rubber weapon parity: failing to bounce falls through to super.hitTarget,
      // removing the projectile and damaging the terminal target a second time.
    }
    remove();
    if (hit) damageTarget(target);
  }

  private void damageTarget(Selectable<?> target) {
    if (target instanceof Unit unitTarget) {
      if (AppConfig.LEGACY_DETERMINISTIC) {
        getSrc().getWorld().getRandom().nextInt(5);
        getSrc().getWorld().getRandom().nextFloat();
      }
      getSrc().getWorld().getNotificationListener().onUnitAttack(getSrc(), unitTarget);
    }
    target.hit(spec.damage(), dir_x, dir_y, getSrc().getOwner());
  }

  public final float getStartZ() {
    return start_z;
  }

  public final float getDestZ() {
    return dest_z;
  }

  public final float getTime() {
    return time;
  }

  public final float getTimeLimit() {
    return time_limit;
  }
}
