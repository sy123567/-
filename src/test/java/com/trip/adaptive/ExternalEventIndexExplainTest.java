package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

class ExternalEventIndexExplainTest {
  @Test
  @EnabledIf("mysqlReachable")
  void explainShowsIndexAfterItIsAdded() throws Exception {
    Process process =
        new ProcessBuilder("bash", "scripts/measure-external-event-index.sh")
            .redirectErrorStream(true)
            .start();
    String output = new String(process.getInputStream().readAllBytes());
    boolean finished = process.waitFor(180, TimeUnit.SECONDS);
    assertThat(finished).isTrue();
    assertThat(process.exitValue()).isZero();
    Path report = Path.of("docs/measurements/external-event-index.txt");
    assertThat(Files.exists(report)).isTrue();
    String reportText = Files.readString(report);
    assertThat(reportText).contains("idx_external_event_idempotency");
    assertThat(reportText).contains("rows=");
    System.out.println(reportText);
    System.out.println(output);
  }

  public static boolean mysqlReachable() {
    try (java.net.Socket socket = new java.net.Socket()) {
      socket.connect(new java.net.InetSocketAddress("127.0.0.1", 3306), 300);
      return true;
    } catch (IOException ex) {
      return false;
    }
  }
}
