package app.frequencymobile.radio;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import java.lang.reflect.*;
import java.io.*;
import static org.junit.Assert.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowToast;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="w412dp-h893dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FooterTest {
 static String scan;
 int requestedScans;
 MainActivity a;
 Catalog catalog;
 SharedPreferences prefs;
 static Object get(Object obj,String name) throws Exception {
    Field f=obj.getClass().getDeclaredField(name); f.setAccessible(true);return f.get(obj);
 }
 static void put(Object obj,String name,Object value)throws Exception{
    Field f=obj.getClass().getDeclaredField(name);f.setAccessible(true);f.set(obj,value);
 }
 static void call(Object obj,String name)throws Exception{
    Method m=obj.getClass().getDeclaredMethod(name);m.setAccessible(true);m.invoke(obj);
 }
 @Before public void prepare()throws Exception{
   Application app=RuntimeEnvironment.getApplication();
   // Each simulated app owns its preferences. Do not retain a catalogue from a previous activity sandbox.
   Field instance=Catalog.class.getDeclaredField("instance");
   instance.setAccessible(true);
   instance.set(null,null);
   catalog=Catalog.get(app);
   prefs=app.getSharedPreferences(RadioService.PREFS,0);
   prefs.edit().clear().putString("game",catalog.games.get(0).id).putStringSet(RadioService.FAVOURITES_KEY,Set.of(catalog.stations.get(0).id)).commit();
   RadioDiscovery replacement=(RadioDiscovery)java.lang.reflect.Proxy.newProxyInstance(RadioDiscovery.class.getClassLoader(), new Class<?>[]{RadioDiscovery.class},(o,m,t)-> {
      switch (m.getName()){
      case "requestScan":requestedScans++;return null;
      case "recordings":return com.google.common.util.concurrent.Futures.immediateFuture(java.util.List.of());
      case "source":return new RadioDiscovery.Source("sample",900000);
      case "availableStationIds":{Set<String> s=new HashSet<>();for(var e:catalog.stations)s.add(e.id);return s;}
      case "discoveryProgress":return scan;
      case "discoveryStatus":return "Ready";
      case "initialScanComplete":case "scanRequested":return true;
      case "localCatalogue":return com.google.common.util.concurrent.Futures.immediateFuture(true);
      default: if(m.getReturnType()==boolean.class)return false;if(m.getReturnType()==int.class)return 0;return null;
      }
   });
   put(catalog,"discovery",replacement);
   scan=null;
   a=Robolectric.buildActivity(MainActivity.class).create().visible().get();
   shadowOf(Looper.getMainLooper()).idle();
 }
 static void idle(int ms){shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS);}
 static void layout(View v) {
    v.measure(View.MeasureSpec.makeMeasureSpec(1236,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(2679,View.MeasureSpec.EXACTLY));
    v.layout(0,0,1236,2679);
 }
 static int y(View v){int[] q=new int[2];v.getLocationInWindow(q);return q[1];}
 static void render(View v,String filename) throws Exception{
    Bitmap b=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
    v.draw(new Canvas(b));
    try(FileOutputStream stream=new FileOutputStream(new File(System.getProperty("snapdir"),filename+".png"))){
       b.compress(Bitmap.CompressFormat.PNG,100,stream);
    }
    b.recycle();
 }
 @Test public void allLayoutsStayStill() throws Exception {
    for(var skin:NowPlayingSkin.values()){
      prefs.edit().remove(ShuffleScope.KEY).commit();
      skin.save(prefs);
      call(a,"showNowPlaying");
      idle(40);
      Object controls=get(a,"expanded");
      assertNotNull(controls);
      Dialog dialog=(Dialog)get(a,"radioDialog");
      View root=dialog.getWindow().getDecorView();
      View button=(View)get(controls,"shuffleButton");
      TextView footer=(TextView)get(controls,"discoveryFooter");
      layout(root);
      int dock=y(button),base=y(footer);
      assertTrue(skin.name(),dock>0 && base>=dock+button.getHeight());
      assertEquals(View.INVISIBLE,footer.getVisibility());
      assertFalse(button.isLongClickable());
      assertFalse(button.performLongClick());
      int old=ShadowToast.shownToastCount();
      assertTrue(button.performClick());
      idle(50);layout(root);
      assertEquals(getString(ShuffleScope.ALL),footer.getText().toString());
      assertEquals(View.VISIBLE,footer.getVisibility());
      assertEquals(dock,y(button));
      assertEquals(base,y(footer));
      assertNull(get(a,"controlHint"));assertEquals(old,ShadowToast.shownToastCount());
      render(root,skin.name()+"-mode");
      scan="Checking radios · 9/165 checked · 165 available";
      call(a,"updateDiscoveryFooters");
      idle(1190);layout(root);
      assertEquals(getString(ShuffleScope.ALL),footer.getText().toString());
      button.performClick();idle(1060);layout(root);
      assertEquals(getString(ShuffleScope.GAME),footer.getText().toString());
      assertEquals(dock,y(button));
      scan="Checking radios · 21/165 checked · 165 available";
      call(a,"updateDiscoveryFooters");
      idle(1050);layout(root);
      assertEquals(scan,footer.getText().toString());
      assertEquals(dock,y(button));assertEquals(base,y(footer));
      render(root,skin.name()+"-scan");
      scan=null;call(a,"updateDiscoveryFooters");
      layout(root);assertEquals(View.INVISIBLE,footer.getVisibility());assertEquals(dock,y(button));
      button.performClick();
      assertEquals(getString(ShuffleScope.FAVOURITES),footer.getText().toString());
      button.performClick();assertEquals(getString(ShuffleScope.SEQUENTIAL),footer.getText().toString());
      idle(2100);layout(root);assertEquals(View.INVISIBLE,footer.getVisibility());assertEquals(dock,y(button));
      System.out.println("VERIFIED "+skin.name()+" button Y="+dock+", status Y="+base);
      dialog.dismiss();idle(10);
    }
 }
 String getString(ShuffleScope scope){return a.getString(scope.label);}
 @Test public void settingsAndMini() throws Exception {
    View mini=(View)get(get(a,"mini"),"shuffleButton");
    assertFalse(mini.isLongClickable());mini.performClick();
    TextView footer=(TextView)get(a,"discoveryFooter");
    assertEquals(getString(ShuffleScope.ALL),footer.getText().toString());
    call(a,"showSettings");
    Dialog settings=(Dialog)get(a,"openDialog");
    assertNotNull(settings);
    assertFalse(hasOrder(settings.getWindow().getDecorView()));
 }
 static boolean hasOrder(View v){
    if(v instanceof TextView t && t.getText().toString().equalsIgnoreCase("Station order"))return true;
    if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)if(hasOrder(g.getChildAt(i)))return true;
    return false;
 }
 static void syncScene(Artwork.Slideshow v) throws Exception {
    Field f=Artwork.Slideshow.class.getDeclaredField("DECODER"); f.setAccessible(true);
    ((ExecutorService)f.get(null)).submit(()->{}).get(15,TimeUnit.SECONDS);
    shadowOf(Looper.getMainLooper()).idle();
    assertFalse((boolean)get(v,"loading"));
    assertNotNull(get(v,"current"));
    assertNotNull(get(get(v,"current"),"image"));
 }
 static int checksum(View v) {
    Bitmap out=Bitmap.createBitmap(320,693,Bitmap.Config.ARGB_8888);
    Canvas c=new Canvas(out);c.scale(320f/v.getWidth(),693f/v.getHeight());v.draw(c);
    int[] values=new int[320*693];out.getPixels(values,0,320,0,0,320,693);out.recycle();
    return Arrays.hashCode(values);
 }
 @Test public void pickerMovementAndRetuning() throws Exception {
    for(var skin:List.of(NowPlayingSkin.CAROUSEL,NowPlayingSkin.WHEEL)) {
       skin.save(prefs);
       call(a,"showNowPlaying"); idle(45);
       Object controls=get(a,"expanded");
       Dialog dialog=(Dialog)get(a,"radioDialog");
       View root=dialog.getWindow().getDecorView();layout(root);
       Artwork.Slideshow view=(Artwork.Slideshow)get(controls,"pickerSlideshow");
       assertNotNull(view);syncScene(view);
       assertEquals(0L,get(view,"fadeDuration"));
       Object old=get(view,"current");
       Catalog.Game orig=(Catalog.Game)get(old,"game");
       int opening=(int)get(view,"index");
       int hash=checksum(view);
       idle(7600);
       assertNotEquals("No pan detected on "+skin,hash,checksum(view));
       assertSame(old,get(view,"current"));
       idle(10700);
       checksum(view);syncScene(view);
       assertNotSame(old,get(view,"current"));
       assertEquals((opening+1)%orig.artwork.size(),get(view,"index"));
       assertSame(old,get(view,"previous"));
       assertEquals(2300L,get(view,"fadeDuration"));
       idle(2400);
       checksum(view);assertNull(get(view,"previous"));
       Object next=get(view,"current");
       Catalog.Game other=catalog.games.stream().filter(g->g.id.equals("sa")).findFirst().get();
       Method update=controls.getClass().getDeclaredMethod("update",Catalog.Station.class,boolean.class,String.class);
       update.setAccessible(true);
       update.invoke(controls,catalog.games.get(0).stations.get(0),false,"Paused");
       update.invoke(controls,other.stations.get(0),false,"Paused");
       assertSame(view,get(controls,"pickerSlideshow"));
       assertSame(next,get(view,"current"));
       syncScene(view);
       assertSame(other,get(get(view,"current"),"game"));
       assertSame(next,get(view,"previous"));
       assertEquals((long)TuningSound.SHUFFLE_MS,get(view,"fadeDuration"));
       idle(960);checksum(view);assertNull(get(view,"previous"));
       Object inGame=get(view,"current");
       update.invoke(controls,other.stations.get(1),false,"Paused");
       syncScene(view);assertSame(inGame,get(view,"current"));
       System.out.println("VERIFIED "+skin+" pan, slide, cross-game fade, interrupted switch and same-game continuity");
       dialog.dismiss();idle(20);
    }
 }
 static View named(View v,String name){
    if(v instanceof TextView t && name.contentEquals(t.getText()))return v;
    if(v instanceof ViewGroup g) for(int i=0;i<g.getChildCount();i++){
       View hit=named(g.getChildAt(i),name);if(hit!=null)return hit;
    }
    return null;
 }
 void chooseBackground(int index) throws Exception{
    Dialog settings=(Dialog)get(a,"openDialog");
    View label=named(settings.getWindow().getDecorView(),"Player background");
    assertNotNull(label);
    ((View)label.getParent()).performClick();idle(50);
    AlertDialog choice=(AlertDialog)get(a,"settingsChoiceDialog");
    var list=choice.getListView();
    assertEquals(1-index,list.getCheckedItemPosition());
    assertEquals(index==1?"Fixed":"Moving",list.getAdapter().getItem(index));
    list.performItemClick(list.getChildAt(index),index,index);
    idle(60);
    assertNotNull(named(settings.getWindow().getDecorView(),index==1?"Fixed":"Moving"));
 }
 @Test public void fixedBackgroundAcrossSkins() throws Exception{
    assertEquals(BackgroundMode.MOVING,BackgroundMode.selected(prefs));
    NowPlayingSkin.CAROUSEL.save(prefs);
    call(a,"showNowPlaying");idle(40);
    call(a,"showSettings");idle(45);
    chooseBackground(1);
    assertEquals(BackgroundMode.FIXED,BackgroundMode.selected(prefs));
    assertEquals(false,get(get(get(a,"expanded"),"pickerSlideshow"),"moving"));
    ((Dialog)get(a,"openDialog")).dismiss();idle(30);
    ((Dialog)get(a,"radioDialog")).dismiss();idle(30);
    for(var skin: NowPlayingSkin.values()) {
       skin.save(prefs);call(a,"showNowPlaying");idle(40);
       Dialog dialog=(Dialog)get(a,"radioDialog");
       View root=dialog.getWindow().getDecorView();layout(root);
       Object controls=get(a,"expanded");
       ViewGroup backdrop=(ViewGroup)get(controls,"backdrop");
       Artwork.Slideshow view=(Artwork.Slideshow)backdrop.getChildAt(backdrop.getChildCount()-1);
       syncScene(view);idle(2200);layout(root);
       assertEquals(false,get(view,"moving"));
       Object initial=get(view,"current");
       int hash=checksum(view);
       idle(21000);assertEquals(hash,checksum(view));syncScene(view);
       assertSame(initial,get(view,"current"));
       if(skin==NowPlayingSkin.WHEEL || skin==NowPlayingSkin.CAROUSEL){
           var other=catalog.games.stream().filter(g->g!=getGame(initial)).findFirst().get();
           view.switchGame(other);syncScene(view);idle(1200);
           int changed=checksum(view);assertNotEquals(hash,changed);idle(3000);assertEquals(changed,checksum(view));
       }
       System.out.println("VERIFIED fixed "+skin);
       dialog.dismiss();idle(30);
    }
    call(a,"showSettings");idle(45);chooseBackground(0);
    assertEquals(BackgroundMode.MOVING,BackgroundMode.selected(prefs));
 }
 static Catalog.Game getGame(Object slide){try{return(Catalog.Game)get(slide,"game");}catch(Exception e){throw new RuntimeException(e);}}
 @Test public void wheelHoldOpensTappedStation() throws Exception {
    NowPlayingSkin.WHEEL.save(prefs);
    call(a,"showNowPlaying");idle(80);
    Object controls=get(a,"expanded");
    Object picker=get(controls,"picker");
    var tiles=(List<ImageView>)get(picker,"tiles");
    var pool=(List<Catalog.Station>)get(picker,"stations");
    var active=(Catalog.Station)get(picker,"current");
    assertTrue(pool.size()>1);
    for(int i=0;i<tiles.size();i++){
       Catalog.Station target=i==pool.size()?active:pool.get(i);
       assertTrue(tiles.get(i).performLongClick());idle(30);
       Dialog dialog=(Dialog)get(a,"recordingDialog");assertNotNull(dialog);
       assertNotNull(named(dialog.getWindow().getDecorView(),target.name));
       assertSame(active,get(picker,"current"));dialog.dismiss();idle(30);
    }
 }
 @Test public void manualChoiceSurvivesReloadAndAutomaticChange() throws Exception {
    var app=RuntimeEnvironment.getApplication();
    var discovery=new StationDiscovery(app,new YouTubeClientConnection(null));
    String id="vc/flash-fm";
    RankedSource manual=new RankedSource(new VideoCandidate("Fixture0021","Flash FM",null,null,3490,""),90,3600,0.03,"ok");
    RankedSource exact=new RankedSource(new VideoCandidate("Fixture0022","Flash FM",null,null,3600,""),95,3600,0,"ok");
    var record=new StationRecord(SourceStatus.AVAILABLE,"test",exact,List.of(manual),1L,2L,0L,1L,0L,0,Set.of(),null,false);
    var db=new SourceCatalogue(1,2,Map.of(id,record),true,0L,0L,0L,Set.of(),Set.of());
    put(discovery,"saved",db);
    assertEquals(exact,discovery.availableSource(id));
    ((Map)get(discovery,"checkedRecordings")).put(id,Map.of("Fixture0021",manual));
    discovery.preferRecording(id,"Fixture0021");
    var loaded=new StationDiscovery(app,new YouTubeClientConnection(null));
    put(loaded,"saved",db);
    assertEquals(manual,loaded.availableSource(id));
    loaded.preferRecording(id,"Fixture0022");
    assertEquals(exact,loaded.availableSource(id));
 }
 @Test public void settingsCheckNowDispatchesOnce() throws Exception {
    call(a,"showSettings");idle(40);
    Dialog dialog=(Dialog)get(a,"openDialog");
    View button=named(dialog.getWindow().getDecorView(),"Check stations now");
    assertNotNull(button);
    assertTrue(button.performClick());idle(20);
    assertEquals(1,requestedScans);
 }
 @Test public void manualResumeClearsPauseAndPreservesCheckpoint() throws Exception {
    var discovery=new StationDiscovery(RuntimeEnvironment.getApplication(),new YouTubeClientConnection(null));
    var db=new SourceCatalogue(1,2,Map.of(),true,123L,0L,0L,Set.of(),Set.of());
    put(discovery,"saved",db);put(discovery,"requested",true);
    put(discovery,"issue","Checks paused");put(discovery,"resumeAfter",Long.MAX_VALUE);
    discovery.requestScan();
    assertEquals(0L,get(discovery,"resumeAfter"));assertNull(get(discovery,"issue"));
    assertSame(db,get(discovery,"saved"));assertEquals(true,get(discovery,"resumeRequested"));
    discovery.setInUse(this,true);
    assertNotNull(get(discovery,"worker"));
    discovery.setInUse(this,false);
 }
 @Test public void media3HandsOffOnlyTheSecondActiveFailure() throws Exception {
    YouTubeRadioApplication app=(YouTubeRadioApplication)RuntimeEnvironment.getApplication();
    String video="Fixture0001";
    app.playbackState(video,false,true);
    var policy=(androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy)
        get(app.mediaSourceFactory(),"loadErrorHandlingPolicy");
    var spec=new androidx.media3.datasource.DataSpec(android.net.Uri.parse("ytstation://catalog/test/a?video="+video));
    var event=new androidx.media3.exoplayer.source.LoadEventInfo(1L,spec,0L);
    var data=new androidx.media3.exoplayer.source.MediaLoadData(androidx.media3.common.C.DATA_TYPE_MEDIA);
    for(int attempt=1;attempt<=3;attempt++){
        if(attempt==3)app.playbackState("Fixture0002",false,true);
        IOException error=new IOException("local fixture",new java.net.SocketTimeoutException());
        error.addSuppressed(new LoadContext(video,"SABR","read",true));
        var failure=new androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo(event,data,error,attempt);
        long delay=policy.getRetryDelayMsFor(failure);
        assertEquals(attempt==2,delay==androidx.media3.common.C.TIME_UNSET);
        assertEquals(attempt==2,LoadRecovery.INSTANCE.matches(new IOException(error),video));
    }
    app.playbackState(null,false,false);
 }
 @Test public void newDefaultsAndSavedSkins() {
    assertArrayEquals(new NowPlayingSkin[]{NowPlayingSkin.CAROUSEL, NowPlayingSkin.WHEEL,
        NowPlayingSkin.SYNTHPOP, NowPlayingSkin.RETRO, NowPlayingSkin.MODERN},NowPlayingSkin.values());
    assertSame(NowPlayingSkin.CAROUSEL,NowPlayingSkin.selected(prefs));
    assertSame(BackgroundMode.MOVING,BackgroundMode.selected(prefs));
    BackgroundMode.FIXED.save(prefs);
    for (var skin : NowPlayingSkin.values()) {
        skin.save(prefs);
        assertSame(skin,NowPlayingSkin.selected(prefs));
        assertSame(BackgroundMode.FIXED,BackgroundMode.selected(prefs));
    }
 }

 @Test public void gameSortAcrossGalleryPickerAndCar() throws Exception {
    var master = new ArrayList<>(catalog.games);
    var stations = new ArrayList<>(catalog.stations);
    var newest = new ArrayList<>(master);
    Collections.reverse(newest);
    assertEquals(newest,catalog.availableGames());
    assertEquals("vi",newest.get(0).id);
    assertEquals("gta1",master.get(0).id);
    put(a,"browsingGames",true);
    put(a,"browsingFavourites",false);
    Method draw=MainActivity.class.getDeclaredMethod("renderContent",int.class);
    draw.setAccessible(true);
    draw.invoke(a,0);
    idle(25);
    var root=(View)get(a,"root"); layout(root);
    var cards=(List<?>)get(a,"visibleGameCards");
    assertSame(newest.get(0),get(cards.get(0),"entry"));
    var label=(TextView)named(root,a.getString(R.string.games_newest));
    assertNotNull(label);
    assertEquals(0,label.getLayout().getEllipsisCount(0));
    render(root,"games-descending");
    var button=(View)label.getParent().getParent();
    assertTrue(button.getHeight()>=48*a.getResources().getDisplayMetrics().density);
    assertTrue(button.performClick()); idle(30); layout(root);
    assertEquals(master,catalog.availableGames());
    assertSame(master.get(0),get(cards.get(0),"entry"));
    assertNotNull(named(root,a.getString(R.string.games_oldest)));
    assertTrue(prefs.getBoolean(Catalog.OLDEST_FIRST,false));
    assertTrue(Catalog.get(a).oldestFirst());
    render(root,"games-ascending");
    var library=new RadioLibrary(a,catalog);
    assertEquals(RadioLibrary.GAME_PREFIX+master.get(0).id,
        library.children(RadioLibrary.GAMES,Set.of()).get(0).mediaId);
    // The original-layout picker shares the saved direction. Toggling also reorders car browsing.
    Object original=get(a,"game");
    call(a,"showGamePicker");idle(30);
    ScrollView picker=(ScrollView)get(a,"gamePickerScroll");
    LinearLayout heading=(LinearLayout)((ViewGroup)picker.getParent()).getChildAt(0);
    View sort=heading.getChildAt(1);
    assertTrue(sort.getContentDescription().toString().contains(a.getString(R.string.games_oldest)));
    assertNotNull(named(picker,master.get(0).name));
    assertTrue(sort.performClick());idle(20);
    assertTrue(sort.getContentDescription().toString().contains(a.getString(R.string.games_newest)));
    assertEquals(newest,catalog.availableGames());
    assertEquals(RadioLibrary.GAME_PREFIX+newest.get(0).id,
        library.children(RadioLibrary.GAMES,Set.of()).get(0).mediaId);
    assertSame(original,get(a,"game"));
    assertEquals(master,catalog.games);
    assertEquals(stations,catalog.stations);
    ((Dialog)get(a,"openDialog")).dismiss();
 }

 @Test public void reverseSweepMirrorsForwardAndCleansUpAcrossGames() throws Exception {
    var from=catalog.games.get(0).stations;
    var to=catalog.games.get(1).stations;
    for(boolean wheel:new boolean[]{false,true}){
       StationPicker picker=new StationPicker(a,wheel,x->{},x->{},null);
       a.setContentView(picker);
       picker.show(from.get(0),from,""); layout(picker);
       for(int direction:new int[]{-1,1}){
          var old=direction<0?from.get(0):to.get(2);
          var pool=direction<0?to:from;
          int index=direction<0?2:0;
          var target=pool.get(index);
          picker.show(target,pool,"");
          picker.spin(old,catalog.stations,direction);
          layout(picker);
          var animator=(android.animation.ValueAnimator)get(picker,"sweep");
          assertNotNull(animator);
          assertEquals(TuningSound.SHUFFLE_MS,animator.getDuration());
          animator.setCurrentFraction(.4f);
          if(wheel){
             assertNotNull(get(picker,"outgoing"));
             float end=(float)get(picker,"endTurn");
             assertTrue(direction*(end-(float)get(picker,"startTurn"))>=1f);
             assertEquals((float)index/pool.size(),end-(float)Math.floor(end),.00001f);
             for(var image:(List<ImageView>)get(picker,"tiles"))assertTrue(image.getScaleX()<=1.321f);
          }else{
             var strip=(List<ImageView>)get(picker,"strip");
             assertTrue(strip.get(1).getTranslationX()*direction<0);
             assertEquals(target.name,strip.get(strip.size()-2).getContentDescription());
             assertEquals(pool.get(Math.floorMod(index+direction,pool.size())).name,strip.get(strip.size()-1).getContentDescription());
          }
          animator.end();
          assertNull(get(picker,"sweep"));
          assertNull(get(picker,"outgoing"));
          assertTrue(((List<?>)get(picker,"strip")).isEmpty());
          assertSame(target,get(picker,"current"));
       }
    }
 }
}
