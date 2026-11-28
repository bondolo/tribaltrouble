package com.oddlabs.tt.net;

import com.oddlabs.net.MessageCodecContractTest;
import com.oddlabs.net.WireFormat;
import java.util.List;

final class PeerHubMessageCodecTest extends MessageCodecContractTest<PeerHubMessage> {
  @Override
  protected Class<PeerHubMessage> messageType() {
    return PeerHubMessage.class;
  }

  @Override
  protected List<PeerHubMessage> sampleMessages() {
    return List.of(
        new PeerHubMessage.Chat("attack north", true),
        new PeerHubMessage.Chat("gl hf", false),
        new PeerHubMessage.Chat("", false),
        new PeerHubMessage.Chat("Skål ⚔", true),
        new PeerHubMessage.Beacon(0f, 0f),
        new PeerHubMessage.Beacon(128.5f, 256.25f));
  }

  @Override
  protected List<byte[]> invalidPayloads(WireFormat format) {
    if (!format.equals(WireFormat.JSON_V1)) {
      return List.of();
    }
    return utf8Payloads(
        "null", "{\"type\":\"Bogus\"}", "{\"type\":\"Chat\",\"team\":true}", "{\"type\":\"Chat\",\"text\":null}");
  }
}
