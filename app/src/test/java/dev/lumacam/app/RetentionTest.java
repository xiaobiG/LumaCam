package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;
import static dev.lumacam.app.Retention.*;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class RetentionTest {
  @org.junit.Rule public TemporaryFolder temp = new TemporaryFolder();
  private static final long NOW = 20000L * DAY;

  private File dir() {
    return temp.getRoot();
  }

  private File add(String name, int age) throws Exception {
    File f = temp.newFile(name);
    Files.write(f.toPath(), new byte[1024]);
    Files.setLastModifiedTime(f.toPath(), FileTime.fromMillis(NOW - age * DAY));
    return f;
  }

  private Plan plan(Rule r, long free) throws Exception {
    return new Plan(scan(dir()), r, NOW, free);
  }

  private List<String> names(Plan p) {
    List<String> n = new ArrayList<>();
    for (Item i : p.candidates) n.add(i.file.getName());
    return n;
  }

  @Test
  public void defaultAndInvalidSettingsNeverClean() throws Exception {
    add("loop_11.mp4", 95);
    add("loop_12.mp4", 1);
    for (String input :
        new String[] {
          "", "loop,0,0,0", "both,-1,512,0", "both,1,100,0", "random,3,512,0", "loop,1,0"
        }) {
      Rule r = Rule.read(input);
      assertThat(r.enabled()).isFalse();
      assertThat(plan(r, 0).candidates).isEmpty();
    }
  }

  @Test
  public void excludesPrivateAndIncompleteFilesEvenAtZeroFreeSpace() throws Exception {
    for (String f :
        new String[] {
          "keep_1.mp4",
          "video_2.lcv",
          "motion_3.mp4",
          "person_4.lcv",
          "photo_5.jpg",
          "pending_6.lcv",
          "writing_7.mp4",
          "loop_bad.mp4",
          "other.txt",
          "continuous_8.lcv"
        }) add(f, 20);
    add("loop_9.lcv", 19);
    add("loop_10.mp4", 3);
    temp.newFile("loop_88.mp4");
    Files.write(temp.newFile("loop_99.lcv").toPath(), new byte[104]);
    Files.createSymbolicLink(
        dir().toPath().resolve("loop_456.mp4"), dir().toPath().resolve("video_2.lcv"));
    Plan p = plan(new Rule(false, 0, 0, 512), 0);
    assertThat(names(p)).containsExactly("loop_9.lcv");
    assertThat(p.shortfall).isEqualTo(512 * MIB - 1024);
    assertThat(apply(dir(), p, NOW, 0, () -> true).removed).isEqualTo(1);
    assertThat(new File(dir(), "video_2.lcv").exists()).isTrue();
  }

  @Test
  public void combinedPolicyDoesNotDoubleCountAndRetainsNewestPerClass() throws Exception {
    add("continuous_1.mp4", 10);
    add("loop_2.lcv", 8);
    add("loop_3.mp4", 7);
    add("loop_4.mp4", 2);
    add("continuous_5.lcv", 1);
    add("loop_6.mp4", 0);
    Rule rule = new Rule(true, 7, 0, 1024);
    Plan p = plan(Rule.read(rule.value()), GIB - 3800);
    assertThat(names(p))
        .containsExactly("continuous_1.mp4", "loop_2.lcv", "loop_3.mp4", "loop_4.mp4")
        .inOrder();
    assertThat(p.expired).isEqualTo(3);
    assertThat(p.lowSpace).isEqualTo(1);
    assertThat(p.bytes).isEqualTo(4096);
    assertThat(p.shortfall).isEqualTo(0);
  }

  @Test
  public void budgetUsesOldestEligibleAndSkipsReaders() throws Exception {
    File read = add("loop_1.lcv", 9);
    add("loop_2.lcv", 5);
    File last = add("loop_3.mp4", 0);
    try (RandomAccessFile f = new RandomAccessFile(last, "rw")) {
      f.setLength(256 * MIB - 1024);
    }
    try (RandomAccessFile f = new RandomAccessFile(read, "rw")) {
      f.setLength(256 * MIB + 1024);
    }
    Files.setLastModifiedTime(read.toPath(), FileTime.fromMillis(NOW - 9 * DAY));
    Files.setLastModifiedTime(last.toPath(), FileTime.fromMillis(NOW));
    LoopStore.hold(read);
    try {
      Plan p = plan(new Rule(false, 0, 512, 0), GIB);
      assertThat(names(p)).containsExactly("loop_2.lcv");
      assertThat(p.overLimit).isEqualTo(1);
      assertThat(apply(dir(), p, NOW, GIB, () -> false).removed).isEqualTo(0);
    } finally {
      LoopStore.release(read);
    }
  }

  @Test
  public void changedPreviewRequiresFreshConfirmation() throws Exception {
    File a = add("loop_1.mp4", 3), b = add("loop_2.mp4", 2);
    add("loop_3.mp4", 0);
    Rule r = new Rule(false, 1, 0, 0);
    Plan p = plan(r, 0);
    assertThat(a.exists()).isTrue();
    LoopStore.protect(b);
    assertThat(apply(dir(), p, NOW, 0, () -> true).changed).isTrue();
    assertThat(a.exists()).isTrue();
    Plan again = plan(r, 0);
    Files.write(a.toPath(), new byte[1025]);
    assertThat(apply(dir(), again, NOW, 0, () -> true).changed).isTrue();
    assertThat(a.exists()).isTrue();
  }

  @Test
  public void continuousOnlyEligibleAfterCommitAndMayBeProtected() throws Exception {
    File f = LoopStore.allocate(dir(), true, true);
    Files.write(f.toPath(), new byte[150]);
    assertThat(kind(f)).isEqualTo(Kind.INCOMPLETE);
    File clip = LoopStore.publish(f);
    assertThat(kind(clip)).isEqualTo(Kind.CONTINUOUS);
    assertThat(kind(LoopStore.protect(clip))).isEqualTo(Kind.PROTECTED);
  }

  @Test
  public void newViewerOrRecoveredFreeSpaceInvalidatesPreview() throws Exception {
    File older = add("loop_1.mp4", 4);
    add("loop_2.mp4", 1);
    Plan preview = plan(new Rule(false, 0, 0, 512), 0);
    assertThat(names(preview)).containsExactly("loop_1.mp4");
    assertThat(apply(dir(), preview, NOW, GIB, () -> true).changed).isTrue();
    LoopStore.hold(older);
    LoopStore.hold(older);
    LoopStore.release(older);
    try {
      assertThat(apply(dir(), preview, NOW, 0, () -> true).changed).isTrue();
      assertThat(older.exists()).isTrue();
    } finally {
      LoopStore.release(older);
    }
  }

  @Test
  public void countRotationHonorsReadersAndIncompleteHeaders() throws Exception {
    File open = add("loop_1.mp4", 7);
    File header = temp.newFile("loop_2.lcv");
    Files.write(header.toPath(), new byte[104]);
    File empty = temp.newFile("loop_3.mp4");
    File stale = add("loop_4.mp4", 6), latest = add("loop_5.mp4", 0);
    LoopStore.hold(open);
    try {
      assertThat(LoopStore.retain(latest, 1)).isEqualTo(1);
      assertThat(open.exists() && header.exists() && empty.exists() && latest.exists()).isTrue();
      assertThat(stale.exists()).isFalse();
    } finally {
      LoopStore.release(open);
    }
  }

  @Test
  public void cancelDuringBatchStopsAtTheNextFile() throws Exception {
    File first = add("loop_1.mp4", 8), second = add("loop_2.mp4", 5);
    add("loop_3.mp4", 0);
    Plan proposal = plan(new Rule(false, 1, 0, 0), GIB);
    Outcome result = apply(dir(), proposal, NOW, GIB, first::exists);
    assertThat(result.changed).isTrue();
    assertThat(result.removed).isEqualTo(1);
    assertThat(second.exists()).isTrue();
  }
}
