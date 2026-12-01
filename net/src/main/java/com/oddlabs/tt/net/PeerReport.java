package com.oddlabs.tt.net;

/// Peer report containing a turn number and its integer report values.
public final class PeerReport {

  private final int turn;
  private final int[] report;

  public PeerReport(int turn, int[] report) {
    this.turn = turn;
    this.report = report;
  }

  public int[] getReport() {
    return report;
  }

  public int getTurn() {
    return turn;
  }
}
