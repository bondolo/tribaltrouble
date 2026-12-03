package com.oddlabs.event;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Verifies event recording mode across deterministic stream implementations.
final class DeterministicModeTest {
  @Test
  void reportsRecordingMode(@TempDir Path tempDir) throws IOException {
    assertFalse(new NotDeterministic().isRecording());

    Path logFile = tempDir.resolve("recording.log");
    SaveDeterministic recorder = new SaveDeterministic(logFile);
    assertTrue(recorder.isRecording());
    recorder.endLog();

    LoadDeterministic playback = new LoadDeterministic(logFile, false);
    assertFalse(playback.isRecording());
    playback.endLog();

    SaveDeterministic wrappedRecorder = new SaveDeterministic(tempDir.resolve("wrapped-recording.log"));
    StackTraceDeterministic wrapped = new StackTraceDeterministic(wrappedRecorder, new NotDeterministic());
    assertTrue(wrapped.isRecording());
    wrapped.endLog();

    SaveDeterministic traceRecorder = new SaveDeterministic(tempDir.resolve("trace-recording.log"));
    StackTraceDeterministic traceWrapped = new StackTraceDeterministic(new NotDeterministic(), traceRecorder);
    assertTrue(traceWrapped.isRecording());
    traceWrapped.endLog();
  }
}
