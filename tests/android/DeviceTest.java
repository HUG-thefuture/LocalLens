package app.locallens.search;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="zh-rCN-w360dp-h760dp-xhdpi")
public class DeviceTest {
  @Test public void persistedFramesRankOncePerFileAndCascadeOnRemoval() {
    Context ctx = RuntimeEnvironment.getApplication();
    Uri a = Uri.parse("content://examples/1"), b=Uri.parse("content://examples/2");
    float[] x = new float[]{1,0}, y = new float[]{0,1};
    Library db = new Library(ctx);
    db.save(a,"item",false,Arrays.asList(new Library.Frame(0,x)));
    db.save(b,"movie",true,Arrays.asList(new Library.Frame(1100,x),new Library.Frame(2200,y)));
    db.close();
    db = new Library(ctx);
    assertEquals(2,db.search(null).size());
    List<Library.Item> results = db.search(y);
    assertEquals(2,results.size());
    assertEquals(b,results.get(0).uri);
    assertEquals(2200L,results.get(0).ms);
    assertEquals(1f,results.get(0).score,0.001f);
    db.save(b,"movie",true,Arrays.asList(new Library.Frame(5533,x)));
    assertEquals(2,db.search(null).size());
    assertEquals(5533L,db.search(y).get(0).ms);
    db.forget(b);
    assertFalse(db.contains(b));
    assertEquals(1,db.search(null).size());
    assertTrue(db.contains(a));
    db.clear();
    assertEquals(0,db.search(null).size());
    try (android.database.Cursor c = db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM frames", null)) {
      assertTrue(c.moveToFirst());
      assertEquals(0, c.getInt(0));
    }
    db.close();
  }

  @Test public void compressedModelIsReadExactlyWithoutLeavingWeightsOnDisk() throws Exception {
    Context ctx = RuntimeEnvironment.getApplication();
    File archive = new File(ctx.getCacheDir(), "test-model.zip");
    byte[] model = new byte[310001];
    for (int i = 0; i < model.length; ++i) model[i] = (byte) (i % 239);
    try (ZipOutputStream output = new ZipOutputStream(new FileOutputStream(archive))) {
      for (int i = 0; i < 4; i++) {
        int offset = model.length * i / 4;
        output.putNextEntry(new ZipEntry("assets/vision.onnx." + i));
        output.write(model, offset, model.length * (i + 1) / 4 - offset);
        output.closeEntry();
      }
    }
    try (PackedModel data = new PackedModel(archive.getPath(), "vision.onnx")) {
      assertTrue(data.data.isDirect());
      assertEquals(model.length, data.data.remaining());
      byte[] copy = new byte[model.length];
      data.data.get(copy);
      assertArrayEquals(model, copy);
    } finally { assertTrue(archive.delete()); }
    for (int size : new int[]{model.length - 1, model.length + 1}) {
      try {
        PackedModel.inflate(new ByteArrayInputStream(model), ByteBuffer.allocateDirect(size));
        fail("wrong model size");
      } catch (IOException expected) { assertNotNull(expected.getMessage()); }
    }
  }

  @Test public void cacheUsesExactPixelsAndExpiresWithLastReferencedFile() {
    Context ctx = RuntimeEnvironment.getApplication();
    Library db = new Library(ctx);
    Uri a = Uri.parse("content://examples/a"), b = Uri.parse("content://examples/b");
    Vectors.PixelKeys keys = new Vectors.PixelKeys(2);
    String first = keys.encode(new int[]{100, 200});
    String edited = keys.encode(new int[]{100, 201});
    assertNotEquals(first, edited);
    assertEquals(first, keys.encode(new int[]{100, 200}));
    float[] v = new float[512];
    v[11] = .375f;
    v[413] = .625f;
    assertNull(db.findEmbedding(first));
    db.save(a, "same", false, Arrays.asList(new Library.Frame(0, v, first)));
    assertArrayEquals(v, db.findEmbedding(first), 0);
    assertNull(db.findEmbedding(edited));
    db.save(b, "video", true, Arrays.asList(
            new Library.Frame(500, v, first), new Library.Frame(1500, v, first)));
    db.forget(a);
    assertArrayEquals(v, db.findEmbedding(first), 0);
    assertEquals(500, db.search(v).get(0).ms);
    db.forget(b);
    assertNull(db.findEmbedding(first));
    db.close();
  }

  @Test public void compatibleWithExistingV1Index() {
    Context ctx = RuntimeEnvironment.getApplication();
    File path = new File(ctx.getNoBackupFilesDir(), "library.db");
    try (android.database.sqlite.SQLiteDatabase old =
                 android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(path, null)) {
      old.execSQL("CREATE TABLE media(id INTEGER PRIMARY KEY, uri TEXT UNIQUE NOT NULL, name TEXT NOT NULL, video INTEGER NOT NULL)");
      old.execSQL("CREATE TABLE frames(media_id INTEGER NOT NULL REFERENCES media(id) ON DELETE CASCADE, ms INTEGER NOT NULL, embedding BLOB NOT NULL)");
      old.execSQL("INSERT INTO media VALUES (1,'content://examples/old','old.jpg',0)");
      old.execSQL("INSERT INTO frames VALUES(1,0,?)", new Object[]{Vectors.pack(new float[]{1f,0f})});
      old.setVersion(1);
    }
    Library db = new Library(ctx);
    assertEquals(2, db.getReadableDatabase().getVersion());
    List<Library.Item> rows = db.search(new float[]{1,0});
    assertEquals(1, rows.size());
    assertEquals("old.jpg", rows.get(0).name);
    assertEquals(1f, rows.get(0).score, 0);
    assertNull(db.findEmbedding("absent"));
    db.clear();
    db.close();
  }

  @Test public void samplePositionsAreUnchanged() {
    assertArrayEquals(new long[]{0}, Media.sampleTimes(0));
    assertArrayEquals(new long[]{500,1500,2500}, Media.sampleTimes(3000));
    assertArrayEquals(new long[]{3875,11625,19375,27125}, Media.sampleTimes(31000));
    assertEquals(12, Media.sampleTimes(3600000).length);
  }

  private static Object field(MainActivity a, String name) throws Exception {
    Field f = MainActivity.class.getDeclaredField(name);
    f.setAccessible(true);
    return f.get(a);
  }

  // A completed database read can dispatch a pending import to the same worker.
  private static void drain(MainActivity a) throws Exception {
    for(int i=0;i<3;i++){
      ((ExecutorService)field(a,"WORKER")).submit(()->{}).get(10,TimeUnit.SECONDS);
      shadowOf(Looper.getMainLooper()).idle();
    }
  }

  @Test public void launchRestrictsAccessToSelectedLocalFiles() throws Exception {
    ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup().visible();
    MainActivity a=ctl.get();
    drain(a);
    Screen s=(Screen)field(a,"screen");
    assertFalse((Boolean)field(a,"busy"));
    assertTrue(s.query.isEnabled());
    assertEquals(PackageManager.PERMISSION_DENIED, a.getPackageManager()
        .checkPermission(android.Manifest.permission.INTERNET, a.getPackageName()));
    assertTrue((a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    a.pick();
    Intent i=shadowOf(a).getNextStartedActivity();
    assertEquals(Intent.ACTION_OPEN_DOCUMENT,i.getAction());
    assertTrue(i.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY,false));
    assertTrue(i.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false));
    assertArrayEquals(new String[]{"image/*","video/*"},i.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
    a.privacy();
    assertNotNull(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog());
    ctl.pause().stop().destroy();
  }

  @Test public void returnedPickerWaitsForReload() throws Exception {
    // Hold startup until the picker has returned. Only the content URI should be queued.
    CountDownLatch gate=new CountDownLatch(1);
    ExecutorService worker=(ExecutorService)field(null,"WORKER");
    worker.submit(()->{gate.await(15,TimeUnit.SECONDS);return null;});
    ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity a=ctl.get();
    try{
      assertTrue((Boolean)field(a,"busy"));
      Uri u=Uri.parse("content://sample/one");
      Intent result=new Intent().setData(u);
      ClipData clip=ClipData.newRawUri("photo",u);
      clip.addItem(new ClipData.Item(Uri.parse("https://example.invalid/photo.jpg")));
      result.setClipData(clip);
      a.onActivityResult(12,Activity.RESULT_OK,result);
      assertEquals(Collections.singleton(u),field(a,"pendingFiles"));
    } finally {
      gate.countDown();
    }
    drain(a);
    assertFalse((Boolean)field(a,"busy"));
    assertEquals(Collections.emptySet(),field(a,"pendingFiles"));
    ctl.pause().stop().destroy();
  }

  @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) public void verifyScreen() throws Exception {
    ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup().visible();
    MainActivity a=ctl.get();
    drain(a);
    Screen s=(Screen)field(a,"screen");
    View v=a.findViewById(android.R.id.content);
    int w=720,h=1440;
    v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
    v.layout(0,0,w,h);
    assertTrue(s.query.getWidth()>180);
    Bitmap image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
    v.draw(new Canvas(image));
    try (FileOutputStream stream = new FileOutputStream("screen.png")) {
      assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, stream));
    }
    ctl.pause().stop().destroy();
  }
}
