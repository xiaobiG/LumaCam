package dev.lumacam.app;

import android.content.Context;
import android.graphics.*;
import com.google.ai.edge.litert.*;
import java.io.IOException;
import java.util.*;

/** Confined to the inference thread. The COCO person class occupies column zero. */
final class PersonDetector implements AutoCloseable {
  private static final int SIDE = 320, CLASSES = 90, ANCHORS = 19206;
  private final int[] pixels = new int[SIDE * SIDE];
  private final byte[] rgb = new byte[pixels.length * 3];
  private final Bitmap tile = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888);
  private final Canvas canvas = new Canvas(tile);
  private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
  private CompiledModel model;
  private List<TensorBuffer> inputs, outputs;
  private int scores = -1;

  PersonDetector(Context context) throws Exception {
    try {
      model =
          CompiledModel.create(
              context.getAssets(), "person.tflite", new CompiledModel.Options(Accelerator.CPU));
      inputs = model.createInputBuffers();
      outputs = model.createOutputBuffers();
      inputs.get(0).writeInt8(rgb);
      model.run(inputs, outputs);
      for (int i = 0; i < outputs.size(); i++) {
        if (outputs.get(i).readFloat().length == ANCHORS * CLASSES) scores = i;
      }
      if (scores < 0) throw new IOException("Unexpected object detector outputs");
    } catch (Exception | LinkageError error) {
      close();
      throw error;
    }
  }

  float score(Bitmap bitmap, boolean center) throws Exception {
    int w = bitmap.getWidth(), h = bitmap.getHeight();
    int cropX = center ? w / 4 : 0, cropY = center ? h / 4 : 0;
    Rect src = new Rect(cropX, cropY, w - cropX, h - cropY);
    float scale = (float) SIDE / Math.max(src.width(), src.height());
    float dx = (SIDE - src.width() * scale) / 2, dy = (SIDE - src.height() * scale) / 2;
    canvas.drawColor(Color.rgb(127, 127, 127));
    canvas.drawBitmap(bitmap, src, new RectF(dx, dy, SIDE - dx, SIDE - dy), paint);
    tile.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE);
    int k = 0;
    for (int p : pixels) {
      rgb[k++] = (byte) (p >>> 16);
      rgb[k++] = (byte) (p >>> 8);
      rgb[k++] = (byte) p;
    }
    inputs.get(0).writeInt8(rgb);
    model.run(inputs, outputs);
    float[] prediction = outputs.get(scores).readFloat();
    float best = 0;
    for (int i = 0; i < prediction.length; i += CLASSES) {
      float value = prediction[i];
      if (!(value > best && value <= 1)) continue;
      boolean person = true;
      for (int j = 1; j < CLASSES; j++)
        if (prediction[i + j] > value) {
          person = false;
          break;
        }
      if (person) best = value;
    }
    return best;
  }

  public void close() {
    if (inputs != null) for (TensorBuffer t : inputs) t.close();
    if (outputs != null) for (TensorBuffer t : outputs) t.close();
    if (model != null) model.close();
    tile.recycle();
  }
}
