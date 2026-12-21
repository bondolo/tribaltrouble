package com.oddlabs.tt.net;

import com.oddlabs.net.JitterConfig;
import com.oddlabs.net.JitterTimeManager;
import com.oddlabs.net.NetworkSelector;
import com.oddlabs.net.TickTimeManager;
import com.oddlabs.net.TimeManager;
import com.oddlabs.router.Router;
import com.oddlabs.router.SessionID;
import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.model.WorldMerkleTree;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.UnitInfo;
import com.oddlabs.util.Utils;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeoutException;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;

/// Orchestrator harness running multiple headless simulation instances in the same JVM process.
public final class HeadlessMultiplayerHarness implements AutoCloseable {
  private static final Logger logger = Logger.getLogger(HeadlessMultiplayerHarness.class.getName());
  private static final int MAX_REPORTED_DIFFS = 20;

  private final NetworkSelector network;
  private final Router router;
  private final SessionID sessionId;
  private final List<HeadlessSimulationInstance> instances;
  private final @Nullable CyclicBarrier startBarrier;
  private final @Nullable CyclicBarrier doneBarrier;
  private final List<InstanceWorker> workers;
  private final List<Thread> workerThreads;

  public HeadlessMultiplayerHarness(
      NetworkSelector network, Router router, SessionID sessionId, List<HeadlessSimulationInstance> instances) {
    this.network = network;
    this.router = router;
    this.sessionId = sessionId;
    this.instances = List.copyOf(instances);
    if (this.instances.size() > 1) {
      int count = this.instances.size();
      this.startBarrier = new CyclicBarrier(count + 1);
      this.doneBarrier = new CyclicBarrier(count + 1);
      List<InstanceWorker> workerList = new ArrayList<>(count);
      List<Thread> threadList = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        InstanceWorker worker = new InstanceWorker(this.instances.get(i), startBarrier, doneBarrier);
        workerList.add(worker);
        Thread thread = Thread.ofPlatform().name("headless-sim-worker-" + i).daemon(true).start(worker);
        threadList.add(thread);
      }
      this.workers = List.copyOf(workerList);
      this.workerThreads = List.copyOf(threadList);
    } else {
      this.startBarrier = null;
      this.doneBarrier = null;
      this.workers = List.of();
      this.workerThreads = List.of();
    }
  }

  /// Creates a new multiplayer harness with an ephemeral local router and instances for each player. Uses {@link
  /// TimeManager#DEFAULT} for real-time wall-clock pacing.
  public static HeadlessMultiplayerHarness create(
      Landscape landscape, WorldParameters worldParams, List<PlayerSlot> playerSlots, List<UnitInfo> unitInfos)
      throws IOException {
    return create(landscape, worldParams, playerSlots, unitInfos, TimeManager.DEFAULT);
  }

  /// Creates a new multiplayer harness running on a deterministic virtual tick clock for accelerated headless
  /// simulation and automated testing.
  public static HeadlessMultiplayerHarness createVirtual(
      Landscape landscape, WorldParameters worldParams, List<PlayerSlot> playerSlots, List<UnitInfo> unitInfos)
      throws IOException {
    return create(landscape, worldParams, playerSlots, unitInfos, new TickTimeManager(), 1);
  }

  /// Creates a new multiplayer harness running on a jittered clock source for testing network synchronization under
  /// synthetic delay and burst conditions.
  public static HeadlessMultiplayerHarness createJittered(
      Landscape landscape,
      WorldParameters worldParams,
      List<PlayerSlot> playerSlots,
      List<UnitInfo> unitInfos,
      JitterConfig jitterConfig)
      throws IOException {
    return create(landscape, worldParams, playerSlots, unitInfos, new JitterTimeManager(jitterConfig));
  }

  /// Creates a new multiplayer harness with custom time manager.
  public static HeadlessMultiplayerHarness create(
      Landscape landscape,
      WorldParameters worldParams,
      List<PlayerSlot> playerSlots,
      List<UnitInfo> unitInfos,
      TimeManager timeManager)
      throws IOException {
    return create(landscape, worldParams, playerSlots, unitInfos, timeManager, PeerHub.DEFAULT_TICKS_PER_CHECKSUM);
  }

  /// Creates a new multiplayer harness with custom time manager and checksum interval.
  public static HeadlessMultiplayerHarness create(
      Landscape landscape,
      WorldParameters worldParams,
      List<PlayerSlot> playerSlots,
      List<UnitInfo> unitInfos,
      TimeManager timeManager,
      int ticksPerChecksum)
      throws IOException {
    return create(landscape, worldParams, playerSlots, unitInfos, timeManager, ticksPerChecksum, SimulationData.load());
  }

  /// Creates a new multiplayer harness with custom time manager, checksum interval, and pre-loaded simulation data.
  public static HeadlessMultiplayerHarness create(
      Landscape landscape,
      WorldParameters worldParams,
      List<PlayerSlot> playerSlots,
      List<UnitInfo> unitInfos,
      TimeManager timeManager,
      int ticksPerChecksum,
      SimulationData simulationData)
      throws IOException {
    NetworkSelector network = new NetworkSelector(timeManager);
    Router router =
        new Router(
            network,
            Utils.getLoopbackAddress(),
            0,
            Logger.getAnonymousLogger(),
            (IOException e) -> logger.warning("Harness router failed: " + e));

    int routerPort = router.getPort();
    SessionID sessionId = new SessionID(1);
    List<HeadlessSimulationInstance> instanceList = new ArrayList<>();

    for (int i = 0; i < playerSlots.size(); i++) {
      boolean isParticipant = playerSlots.get(i).isNetworkPeer();
      if (!isParticipant) {
        continue;
      }
      HeadlessSimulationInstance instance =
          HeadlessSimulationInstance.create(
              i,
              worldParams,
              landscape,
              playerSlots,
              unitInfos,
              network,
              sessionId,
              Utils.getLoopbackAddress().getHostAddress(),
              routerPort,
              ticksPerChecksum,
              simulationData);
      instanceList.add(instance);
    }

    return new HeadlessMultiplayerHarness(network, router, sessionId, instanceList);
  }

  public List<HeadlessSimulationInstance> getInstances() {
    return instances;
  }

  public HeadlessSimulationInstance getInstance(int index) {
    return instances.get(index);
  }

  public Router getRouter() {
    return router;
  }

  public NetworkSelector getNetwork() {
    return network;
  }

  public SessionID getSessionId() {
    return sessionId;
  }

  /// Checks whether all simulation instances have synchronized with the router.
  public boolean allSynchronized() {
    for (HeadlessSimulationInstance instance : instances) {
      if (!instance.isSynchronized()) {
        return false;
      }
    }
    return true;
  }

  /// Pumps network socket I/O and router message processing.
  public void pumpNetwork() throws IOException {
    network.tick();
    router.process();
  }

  /// Waits until all instances have completed the network session handshake.
  public void awaitSynchronized(Duration timeout) throws TimeoutException, InterruptedException, IOException {
    Instant deadline = Instant.now().plus(timeout);
    while (!allSynchronized()) {
      pumpNetwork();
      if (allSynchronized()) {
        return;
      }
      if (Instant.now().isAfter(deadline)) {
        throw new TimeoutException("Timed out waiting for instances to synchronize with router");
      }
      Thread.sleep(2);
    }
  }

  /// Steps the simulation forward by the standard tick duration.
  public void step() throws IOException {
    step(AnimationManager.ANIMATION_SECONDS_PER_TICK);
  }

  /// Steps the simulation forward concurrently across virtual threads by the standard tick duration.
  public void stepConcurrent() throws IOException {
    stepConcurrent(AnimationManager.ANIMATION_SECONDS_PER_TICK);
  }

  /// Steps the simulation forward by the given delta time sequentially.
  public void step(float dt) throws IOException {
    if (network.getTimeManager() instanceof TickTimeManager tickTimeManager) {
      tickTimeManager.advance();
    } else if (network.getTimeManager() instanceof JitterTimeManager jitterTimeManager) {
      jitterTimeManager.advance();
    }
    pumpNetwork();
    int minTick = Integer.MAX_VALUE;
    for (HeadlessSimulationInstance instance : instances) {
      minTick = Math.min(minTick, instance.getTick());
    }
    for (HeadlessSimulationInstance instance : instances) {
      if (instance.getTick() <= minTick) {
        instance.animate(dt);
      }
    }
    pumpNetwork();
  }

  /// Steps the simulation forward by the given delta time concurrently across virtual threads.
  public void stepConcurrent(float dt) throws IOException {
    if (network.getTimeManager() instanceof TickTimeManager tickTimeManager) {
      tickTimeManager.advance();
    } else if (network.getTimeManager() instanceof JitterTimeManager jitterTimeManager) {
      jitterTimeManager.advance();
    }
    pumpNetwork();
    if (instances.size() <= 1) {
      for (HeadlessSimulationInstance instance : instances) {
        instance.animate(dt);
      }
    } else {
      dispatchConcurrent(dt);
    }
    pumpNetwork();
  }

  private void dispatchConcurrent(float dt) {
    if (startBarrier == null || doneBarrier == null) {
      return;
    }
    int minTick = Integer.MAX_VALUE;
    for (HeadlessSimulationInstance instance : instances) {
      minTick = Math.min(minTick, instance.getTick());
    }
    for (InstanceWorker worker : workers) {
      worker.currentDt = dt;
      worker.shouldAnimate = (worker.instance.getTick() <= minTick);
    }
    try {
      startBarrier.await();
      doneBarrier.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new RuntimeException("Simulation tick interrupted", e);
    } catch (BrokenBarrierException e) {
      throw new RuntimeException("Simulation barrier broken", e);
    }
    for (InstanceWorker worker : workers) {
      Throwable t = worker.failure;
      if (t != null) {
        worker.failure = null;
        if (t instanceof RuntimeException re) {
          throw re;
        }
        if (t instanceof Error err) {
          throw err;
        }
        throw new RuntimeException(t);
      }
    }
  }

  /// Runs the harness until all instances reach at least the target tick count using sequential stepping.
  public void runUntilTick(int targetTick, Duration timeout)
      throws TimeoutException, InterruptedException, IOException {
    runUntilTick(targetTick, timeout, false);
  }

  /// Runs the harness until all instances reach at least the target tick count using concurrent virtual thread
  /// stepping.
  public void runUntilTickConcurrent(int targetTick, Duration timeout)
      throws TimeoutException, InterruptedException, IOException {
    runUntilTick(targetTick, timeout, true);
  }

  private void runUntilTick(int targetTick, Duration timeout, boolean concurrent)
      throws TimeoutException, InterruptedException, IOException {
    Instant deadline = Instant.now().plus(timeout);
    boolean isVirtualClock =
        network.getTimeManager() instanceof TickTimeManager
            || (network.getTimeManager() instanceof JitterTimeManager jtm
                && jtm.getConfig().baseClock() instanceof TickTimeManager);
    while (true) {
      boolean allReached = true;
      for (HeadlessSimulationInstance instance : instances) {
        if (instance.getTick() < targetTick) {
          allReached = false;
          break;
        }
      }
      if (allReached) {
        int firstTick = instances.getFirst().getTick();
        boolean allSameTick = true;
        for (int i = 1; i < instances.size(); i++) {
          if (instances.get(i).getTick() != firstTick) {
            allSameTick = false;
            break;
          }
        }
        if (allSameTick) {
          return;
        }
      }
      if (Instant.now().isAfter(deadline)) {
        throw new TimeoutException("Timed out waiting for instances to reach tick " + targetTick);
      }
      if (concurrent) {
        stepConcurrent();
      } else {
        step();
      }
      if (!isVirtualClock) {
        Thread.sleep(2);
      }
    }
  }

  /// Returns true if all instances are currently synchronized at the exact same tick.
  public boolean areTicksAligned() {
    if (instances.isEmpty()) {
      return true;
    }
    int firstTick = instances.getFirst().getTick();
    for (int i = 1; i < instances.size(); i++) {
      if (instances.get(i).getTick() != firstTick) {
        return false;
      }
    }
    return true;
  }

  /// Verifies that all instances have identical state checksums and semantic Merkle trees at the current tick.
  public void verifyChecksums() {
    if (instances.size() < 2) {
      return;
    }
    HeadlessSimulationInstance reference = instances.getFirst();
    int expectedChecksum = reference.getChecksum();
    int expectedTick = reference.getTick();
    WorldMerkleTree expectedTree = WorldMerkleTree.capture(reference.getWorld());
    for (int i = 1; i < instances.size(); i++) {
      HeadlessSimulationInstance instance = instances.get(i);
      int checksum = instance.getChecksum();
      int tick = instance.getTick();
      WorldMerkleTree actualTree = WorldMerkleTree.capture(instance.getWorld());
      if (checksum != expectedChecksum || tick != expectedTick || actualTree.rootHash() != expectedTree.rootHash()) {
        List<WorldMerkleTree.Difference> diffs = WorldMerkleTree.diff(expectedTree, actualTree);
        throw new AssertionError(
            formatDesyncMessage(
                expectedChecksum,
                expectedTick,
                expectedTree.rootHash(),
                i,
                checksum,
                tick,
                actualTree.rootHash(),
                diffs));
      }
    }
  }

  private static String formatDesyncMessage(
      int expectedChecksum,
      int expectedTick,
      long expectedRootHash,
      int instanceIndex,
      int actualChecksum,
      int actualTick,
      long actualRootHash,
      List<WorldMerkleTree.Difference> diffs) {
    StringBuilder sb = new StringBuilder();
    sb.append(
        String.format(
            Locale.ROOT,
            "State mismatch: instance 0 has checksum %d, merkle 0x%016x at tick %d, but instance %d has checksum %d, merkle 0x%016x at tick %d",
            expectedChecksum,
            expectedRootHash,
            expectedTick,
            instanceIndex,
            actualChecksum,
            actualRootHash,
            actualTick));
    if (!diffs.isEmpty()) {
      sb.append(String.format(Locale.ROOT, " (%d Merkle diff%s):", diffs.size(), diffs.size() == 1 ? "" : "s"));
      int limit = Math.min(diffs.size(), MAX_REPORTED_DIFFS);
      for (int i = 0; i < limit; i++) {
        WorldMerkleTree.Difference diff = diffs.get(i);
        sb.append(
            String.format(
                Locale.ROOT, "%n  - %s: expected=%s actual=%s", diff.path(), diff.expectedValue(), diff.actualValue()));
      }
      if (diffs.size() > limit) {
        sb.append(String.format(Locale.ROOT, "%n  ... and %d more", diffs.size() - limit));
      }
    }
    return sb.toString();
  }

  @Override
  public void close() {
    for (HeadlessSimulationInstance instance : instances) {
      try {
        instance.close();
      } catch (Exception e) {
        logger.warning("Error closing instance: " + e);
      }
    }
    try {
      router.close();
    } catch (Exception e) {
      logger.warning("Error closing router: " + e);
    }
    try {
      network.close();
    } catch (Exception e) {
      logger.warning("Error closing network selector: " + e);
    }
    for (InstanceWorker worker : workers) {
      worker.stop();
    }
    if (startBarrier != null) {
      startBarrier.reset();
    }
    for (Thread thread : workerThreads) {
      thread.interrupt();
      try {
        thread.join(100);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
  }

  /// Dedicated worker executing simulation animation ticks for a single instance.
  private static final class InstanceWorker implements Runnable {
    private final HeadlessSimulationInstance instance;
    private final CyclicBarrier startBarrier;
    private final CyclicBarrier doneBarrier;
    private volatile float currentDt;
    private volatile boolean shouldAnimate = true;
    private volatile boolean running = true;
    private volatile @Nullable Throwable failure;

    InstanceWorker(HeadlessSimulationInstance instance, CyclicBarrier startBarrier, CyclicBarrier doneBarrier) {
      this.instance = instance;
      this.startBarrier = startBarrier;
      this.doneBarrier = doneBarrier;
    }

    void stop() {
      running = false;
    }

    @Override
    public void run() {
      while (running) {
        try {
          startBarrier.await();
          if (!running) {
            break;
          }
          try {
            if (shouldAnimate) {
              instance.animate(currentDt);
            }
          } catch (Throwable t) {
            failure = t;
          }
          doneBarrier.await();
        } catch (InterruptedException | BrokenBarrierException e) {
          break;
        }
      }
    }
  }
}
