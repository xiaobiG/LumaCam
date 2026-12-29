package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import java.io.File;
import java.time.*;
import java.util.*;
import org.junit.Test;

public class TimelineTest {
  @Test
  public void groupMediaAndFilterByTimeAndKind() {
    Timeline t =
        new Timeline(
            Arrays.asList(
                new File("motion_100.jpg"),
                new File("motion_300.mp4"),
                new File("person_3600100.lci"),
                new File("person_3600150.lcv"),
                new File("video_9000000.mp4"),
                new File("person_90000000.lcv")),
            ZoneOffset.UTC);
    LocalDate day = LocalDate.ofEpochDay(0);
    assertThat(t.days.size()).isEqualTo(2);
    assertThat(t.days.firstKey()).isEqualTo(day.plusDays(1));
    assertThat(t.at(day, -1, 0).size()).isEqualTo(2);
    assertThat(t.at(day, 1, 2).get(0).primary().getName()).isEqualTo("person_3600150.lcv");
    assertThat(t.at(day, 1, 1)).isEmpty();
    assertThat(t.at(day, 0, 1).get(0).picture.getName()).isEqualTo("motion_100.jpg");
  }

  @Test
  public void missingAndSeparateClipsRemainAccessible() {
    Timeline t =
        new Timeline(
            Arrays.asList(
                new File("motion_1.lci"),
                new File("motion_4002.lcv"),
                new File("motion_4003.lcv"),
                new File("person_4004.lci")),
            ZoneOffset.ofHours(8));
    assertThat(t.at(LocalDate.ofEpochDay(0), 8, 0).size()).isEqualTo(4);
  }
}
