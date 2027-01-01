"""Exercise the complete floating-panel class with a minimal JVM Android fixture."""
import subprocess
from pathlib import Path

from test_chat_profile_transition_frames import UI
from test_client_1350_regressions import method

ROOT = Path(__file__).resolve().parents[1]
SECURITY = ROOT / 'TMessagesProj/src/main/java/app/exteraless/security'


def fixture_sources():
    return {
        'android/content/Context.java': 'package android.content; public class Context {}',
        'android/app/Application.java': '''package android.app;
import android.os.Bundle;
public class Application {
 public int registered;
 public interface ActivityLifecycleCallbacks {
 void onActivityDestroyed(Activity a); void onActivityCreated(Activity a,Bundle s);
 void onActivityStarted(Activity a); void onActivityResumed(Activity a);
 void onActivityPaused(Activity a); void onActivityStopped(Activity a);
 void onActivitySaveInstanceState(Activity a,Bundle s);
 }
 public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c) { registered++; }
 public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks c) { registered--; }
}''',
        'android/app/Activity.java': '''package android.app;
public class Activity extends android.content.Context {
 public final android.widget.FrameLayout content=new android.widget.FrameLayout(this);
 public final Application application=new Application();
 public android.view.View findViewById(int id) { return content; }
 public android.view.Window getWindow() { return new android.view.Window(content); }
 public Application getApplication() { return application; }
 public boolean isFinishing() { return false; } public boolean isDestroyed() { return false; }
}''',
        'android/R.java': 'package android; public class R { public static class id { public static final int content=1; }}',
        'android/os/Bundle.java': 'package android.os; public class Bundle {}',
        'android/os/SystemClock.java': 'package android.os; public class SystemClock { public static long now=1000; public static long elapsedRealtime() { return now; }}',
        'android/graphics/Rect.java': 'package android.graphics; public class Rect { public int top,bottom; }',
        'android/text/TextUtils.java': 'package android.text; public class TextUtils { public enum TruncateAt { MIDDLE,END }}',
        'android/view/Gravity.java': 'package android.view; public class Gravity { public static final int TOP=1,LEFT=2,CENTER=4,CENTER_VERTICAL=8; }',
        'android/view/ViewTreeObserver.java': '''package android.view;
public class ViewTreeObserver {
 public interface OnGlobalLayoutListener { void onGlobalLayout(); }
 public int listeners;
 public void addOnGlobalLayoutListener(OnGlobalLayoutListener l) { listeners++; }
 public void removeOnGlobalLayoutListener(OnGlobalLayoutListener l) { listeners--; }
}''',
        'android/view/Window.java': 'package android.view; public class Window { View root; public Window(View v) { root=v; } public View getDecorView() { return root; }}',
        'android/view/ViewConfiguration.java': 'package android.view; public class ViewConfiguration { public static ViewConfiguration get(android.content.Context c) { return new ViewConfiguration(); } public int getScaledTouchSlop() { return 8; }}',
        'android/view/MotionEvent.java': '''package android.view;
public class MotionEvent {
 public static final int ACTION_DOWN=0,ACTION_MOVE=1,ACTION_UP=2,ACTION_CANCEL=3;
 int action; float x,y;
 public MotionEvent(int a,float x,float y) { action=a;this.x=x;this.y=y; }
 public int getActionMasked() { return action; } public float getRawX() { return x; } public float getRawY() { return y; }
}''',
        'android/view/View.java': '''package android.view;
public class View {
 public static final int VISIBLE=0,INVISIBLE=4,GONE=8,TEXT_ALIGNMENT_CENTER=4;
 public interface OnClickListener { void onClick(View v); }
 public interface OnTouchListener { boolean onTouch(View v,MotionEvent e); }
 public OnClickListener click; public OnTouchListener touch;
 public ViewGroup.LayoutParams params=new ViewGroup.LayoutParams(320,-2);
 public ViewGroup parent;
 public int alignment; public void setTextAlignment(int value) { alignment=value; }
 public int width=400,height=800,visibility=0; public boolean clickable;
 public float x,y;
 public final ViewTreeObserver observer=new ViewTreeObserver();
 public View(android.content.Context c) {}
 public int pl,pt,pr,pb; public Object background; public void setPadding(int l,int t,int r,int b) { pl=l;pt=t;pr=r;pb=b; } public void setElevation(float e) {}
 public void setClickable(boolean b) { clickable=b; }
 public void setVisibility(int v) { visibility=v; } public int getVisibility() { return visibility; }
 public void setOnClickListener(OnClickListener l) { click=l; }
 public void setOnTouchListener(OnTouchListener l) { touch=l; }
 public boolean performClick() { if(click!=null) click.onClick(this); return true; }
 public void setContentDescription(CharSequence s) {}
 public void setBackground(Object b) { background=b; } public void setMinHeight(int h) {}
 public int getWidth() { return width; } public int getHeight() { return height; }
 public int getMeasuredHeight() { return height; }
 public void measure(int w,int h) { width=params.width>0?params.width:320; height=240; }
 public ViewGroup.LayoutParams getLayoutParams() { return params; }
 public void setLayoutParams(ViewGroup.LayoutParams p) { params=p; }
 public void setX(float v) { x=v; } public void setY(float v) { y=v; }
 public float getX() { return x; } public float getY() { return y; }
 public void getLocationOnScreen(int[] p) { p[0]=p[1]=0; }
 public void getWindowVisibleDisplayFrame(android.graphics.Rect r) { r.top=24;r.bottom=height; }
 public ViewTreeObserver getViewTreeObserver() { return observer; }
 public void post(Runnable r) { org.telegram.messenger.AndroidUtilities.runOnUIThread(r,0); }
 public void bringToFront() {}
 public static class MeasureSpec { public static final int EXACTLY=1,AT_MOST=2; public static int makeMeasureSpec(int n,int mode) { return n; }}
}''',
        'android/view/ViewGroup.java': '''package android.view;
public class ViewGroup extends View {
 public static class LayoutParams { public static final int WRAP_CONTENT=-2; public int width,height,l,t,r,b; public float weight; public LayoutParams(int w,int h) { width=w;height=h; }}
 public final java.util.ArrayList<View> children=new java.util.ArrayList<>();
 public ViewGroup(android.content.Context c) { super(c); }
 public void addView(View v,LayoutParams p) { v.params=p; v.parent=this; children.add(v); }
 public void addView(View v) { addView(v,new LayoutParams(-1,-2)); }
 public void removeView(View v) { children.remove(v);v.parent=null; }
 public int getChildCount() { return children.size(); } public View getChildAt(int i) { return children.get(i); }
}''',
        'android/widget/FrameLayout.java': '''package android.widget;
public class FrameLayout extends android.view.ViewGroup {
 public FrameLayout(android.content.Context c) { super(c); }
 public static class LayoutParams extends android.view.ViewGroup.LayoutParams { public LayoutParams(int w,int h,int gravity) { super(w,h); }}
}''',
        'android/widget/LinearLayout.java': '''package android.widget;
public class LinearLayout extends android.view.ViewGroup {
 public static final int VERTICAL=1;
 public LinearLayout(android.content.Context c) { super(c); }
 public void setOrientation(int value) {} public void setGravity(int value) {}
}''',
        'android/widget/TextView.java': '''package android.widget;
public class TextView extends android.view.View {
 public String text=""; public int color,gravity; public boolean fontPadding=true;
 public TextView(android.content.Context c) { super(c); }
 public void setText(CharSequence s) { text=s.toString(); }
 public void setTextSize(float s) {} public void setTypeface(Object o) {}
 public void setTextColor(int c) { color=c; } public void setGravity(int g) { gravity=g; }
 public void setIncludeFontPadding(boolean value) { fontPadding=value; }
 public void setMaxLines(int n) {} public void setSingleLine(boolean b) {}
 public void setEllipsize(android.text.TextUtils.TruncateAt t) {}
 public void setTextIsSelectable(boolean b) {}
}''',
        'android/widget/ScrollView.java': 'package android.widget; public class ScrollView extends android.view.ViewGroup { public ScrollView(android.content.Context c) { super(c); }}',
        'org/telegram/messenger/AndroidUtilities.java': '''package org.telegram.messenger;
public class AndroidUtilities {
 public static java.util.Set<Runnable> tasks=new java.util.HashSet<>();
 public static int dp(float v) { return (int)v; } public static Object bold() { return null; }
 public static void runOnUIThread(Runnable r,long t) { tasks.add(r); }
 public static void cancelRunOnUIThread(Runnable r) { tasks.remove(r); }
}''',
        'org/telegram/messenger/LocaleController.java': '''package org.telegram.messenger;
public class LocaleController { public static String getString(int id) { return "string"+id; }
 public static String formatString(int id,Object... args) { return "Elapsed "+args[0]; }}''',
        'org/telegram/ui/ActionBar/Theme.java': '''package org.telegram.ui.ActionBar;
public class Theme {
 public static final int key_dialogTextBlack=1,key_dialogBackground=2,key_dialogButton=3,key_dialogLineProgress=4,key_dialogTextGray=5;
 public static int getColor(int key) { return key; }
 public static Object createSimpleSelectorRoundRectDrawable(int r,int c,int p) { return new int[]{r,c,p}; }
 public static Object createRoundRectDrawable(int r,int c) { return new int[]{r,c}; }
}''',
        'org/telegram/ui/Components/LayoutHelper.java': '''package org.telegram.ui.Components;
public class LayoutHelper {
 public static android.view.ViewGroup.LayoutParams createLinear(int w,int h) { return new android.view.ViewGroup.LayoutParams(w,h); }
 public static android.view.ViewGroup.LayoutParams createLinear(int w,int h,float weight) { return createLinear(w,h); }
 public static android.view.ViewGroup.LayoutParams createLinear(int w,int h,float weight,int l,int t,int r,int b) { var p=createLinear(w,h,l,t,r,b);p.weight=weight;return p; }
 public static android.view.ViewGroup.LayoutParams createLinear(int w,int h,int l,int t,int r,int b) { var p=createLinear(w,h);p.l=l;p.t=t;p.r=r;p.b=b;return p; }
}''',
        'org/telegram/ui/Components/RadialProgressView.java': '''package org.telegram.ui.Components;
public class RadialProgressView extends android.view.View { public RadialProgressView(android.content.Context c) { super(c); }
 public void setSize(int s) {} public void setProgressColor(int c) {} }''',
        'org/telegram/ui/ActionBar/AlertDialog.java': '''package org.telegram.ui.ActionBar;
public class AlertDialog {
 public static int shown;
 public interface Click { void onClick(Object d,int w); }
 public void show() { shown++; } public void dismiss() {}
 public static class Builder {
 public Builder(android.app.Activity a) {} public Builder setTitle(String s) { return this; }
 public Builder setView(android.view.View v) { return this; }
 public Builder setPositiveButton(String s,Click c) { return this; }
 public AlertDialog create() { return new AlertDialog(); }
 }}''',
    }


def test_floating_panel_status_drag_minimize_completion_and_cleanup(tmp_path):
    sources = fixture_sources()
    import re
    original = (SECURITY / 'VirusTotalFloatingPanel.java').read_text('utf-8')
    names = sorted(set(re.findall(r'R.string.(\w+)', original)))
    sources['org/telegram/messenger/R.java'] = ('package org.telegram.messenger; public class R { public static class string {'
            + ''.join(f'public static final int {name}={i+1};' for i, name in enumerate(names)) + '}}')
    sources['app/exteraless/security/VirusTotalFloatingPanel.java'] = original
    sources['app/exteraless/security/PanelTest.java'] = r'''
package app.exteraless.security;
import android.view.*;
import android.widget.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.messenger.AndroidUtilities;
public class PanelTest {
 static void check(boolean value) { if(!value) throw new AssertionError(); }
 static Object field(Object object,String name) throws Exception {
  var f=object.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(object);
 }
 public static void main(String[] args) throws Exception {
  android.app.Activity activity=new android.app.Activity();
  final int[] cancelled={0};
  VirusTotalFloatingPanel panel=new VirusTotalFloatingPanel(activity,"client.apk",()->cancelled[0]++);
  check(activity.content.getChildCount()==1 && activity.application.registered==1);
  check(!activity.content.clickable && AlertDialog.shown==0);
  LinearLayout card=(LinearLayout)field(panel,"panel");
  TextView handle=(TextView)field(panel,"handle");
  check(card.pl==16 && card.pr==16 && card.pb==16);
  check(((int[])card.background)[0]==28);
  TextView left=(TextView)field(panel,"collapse"), right=(TextView)field(panel,"cancel");
  check(left.params.height==48 && right.params.height==48);
  check(left.gravity==Gravity.CENTER && right.gravity==Gravity.CENTER);
  check(left.alignment==View.TEXT_ALIGNMENT_CENTER && right.alignment==View.TEXT_ALIGNMENT_CENTER);
  check(!left.fontPadding && !right.fontPadding);
  check(left.pl==12 && left.pr==12 && left.pt==0 && left.pb==0);
  check(right.pl==12 && right.pr==12 && right.pt==0 && right.pb==0);
  check(left.params.weight==right.params.weight && left.params.weight==1f);
  check(left.params.l==right.params.r && left.params.r==right.params.l && left.params.r==4);
  check(((int[])left.background)[0]==24 && ((int[])right.background)[0]==24);
  panel.setStatus("Hashing",true);
  ((Runnable)field(panel,"layoutListener") /*unused*/).toString();
 }
}'''.replace('  ((Runnable)field(panel,"layoutListener") /*unused*/).toString();', r'''
  ((ViewTreeObserver.OnGlobalLayoutListener)field(panel,"layoutListener")).onGlobalLayout();
  check(card.params.width==336 && card.width<=activity.content.width);
  TextView status=(TextView)field(panel,"status"), elapsed=(TextView)field(panel,"elapsed");
  check(status.text.equals("Hashing") && elapsed.text.equals("Elapsed 0:00"));
  android.os.SystemClock.now+=301000;
  ((Runnable)field(panel,"ticker")).run(); check(elapsed.text.equals("Elapsed 5:01"));
  panel.setStatus("Queued",true); check(status.text.equals("Queued"));
  ((TextView)field(panel,"collapse")).performClick();
  check(((LinearLayout)field(panel,"body")).visibility==View.GONE);
  check(handle.text.contains("Queued"));
  handle.touch.onTouch(handle,new MotionEvent(MotionEvent.ACTION_DOWN,10,10));
  handle.touch.onTouch(handle,new MotionEvent(MotionEvent.ACTION_MOVE,9000,9000));
  handle.touch.onTouch(handle,new MotionEvent(MotionEvent.ACTION_UP,9000,9000));
  check(card.x>=0 && card.y>=0 && card.x+card.width<=activity.content.width);
  check(cancelled[0]==0 && AlertDialog.shown==0);
  handle.performClick(); check(((LinearLayout)field(panel,"body")).visibility==View.VISIBLE);
  check(VirusTotalFloatingPanel.onPrimary(0xffffffff)==0xff000000);
  check(VirusTotalFloatingPanel.onPrimary(0xff000000)==0xffffffff);
  check(VirusTotalFloatingPanel.blend(0xff000000,0xffffffff,1)==0xffffffff);
  check(VirusTotalFloatingPanel.blend(0xff000000,0xffffffff,0)==0xff000000);
  panel.complete("Report");
  check(AlertDialog.shown==0 && ((View)field(panel,"spinner")).visibility==View.GONE);
  check(!AndroidUtilities.tasks.contains(field(panel,"ticker")));
  ((TextView)field(panel,"action")).performClick(); check(AlertDialog.shown==1);
  panel.onActivityDestroyed(new android.app.Activity()); check(cancelled[0]==0);
  panel.onActivityDestroyed(activity);
  check(cancelled[0]==1 && activity.content.getChildCount()==0);
  check(activity.application.registered==0 && activity.content.observer.listeners==0);
  panel.close(); check(cancelled[0]==1);
  android.app.Activity second=new android.app.Activity();
  VirusTotalFloatingPanel other=new VirusTotalFloatingPanel(second,"file.apk",()->cancelled[0]++);
  other.setStatus("Uploading",true);
  ((TextView)field(other,"cancel")).performClick();
  check(cancelled[0]==2 && second.content.getChildCount()==0);
''')
    for name, value in sources.items():
        path = tmp_path / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(value, encoding='utf-8')
    java_files = [str(tmp_path / name) for name in sources]
    for command in [['javac', '-d', str(tmp_path), *java_files],
                    ['java', '-cp', str(tmp_path), 'app.exteraless.security.PanelTest']]:
        result = subprocess.run(command, capture_output=True, text=True)
        assert result.returncode == 0, result.stdout + result.stderr


def test_panel_coordinates_remain_visible_when_screen_or_keyboard_size_changes(tmp_path):
    source = (SECURITY / 'VirusTotalFloatingPanel.java').read_text('utf-8')
    clamp = method(source, 'static float clamp(')
    code = '''class PanelClamp {
    CLAMP
    public static void main(String[] args) {
        for(int available:new int[]{0,1,40,180,320,400,800,2400})
        for(int size:new int[]{0,40,180,240,320,800})
        for(int inset:new int[]{0,8,24})
        for(float value:new float[]{-10000,-1,0,16,500,10000}) {
            float result=clamp(value,available,size,inset);
            if(result<0 || result>Math.max(0,available-size)) throw new AssertionError();
            if(available>=size+2*inset && (result<inset || result>available-size-inset)) throw new AssertionError();
        }
    }}'''.replace('CLAMP', clamp)
    path = tmp_path / 'PanelClamp.java'
    path.write_text(code)
    for command in [['javac', str(path)], ['java', '-cp', str(tmp_path), 'PanelClamp']]:
        result = subprocess.run(command, capture_output=True, text=True)
        assert result.returncode == 0, result.stdout + result.stderr


def test_waiting_never_opens_a_dialog_or_depends_on_the_original_chat_fragment():
    source = (SECURITY / 'VirusTotalUi.java').read_text('utf-8')
    operation = source[source.index('private static final class Operation'):]
    assert 'private final Activity activity;' in operation
    assert 'private final BaseFragment fragment' not in operation
    assert 'fragment.getParentActivity()' not in operation[operation.index('void start()'):]
    show = method(operation, 'private void showProgress(')
    assert 'new VirusTotalFloatingPanel' in show
    assert 'AlertDialog' not in show and '.showDialog(' not in show
    assert 'ALERT_TYPE_SPINNER' not in operation
    ask = method(operation, 'private void askUpload()')
    assert 'progress.offer(' in ask and 'DiveVirusTotalUploadPrivacy' in ask
    assert '.setPositiveButton(text(R.string.DiveVirusTotalUpload), (d, which) -> upload())' in ask
    assert 'DiveVirusTotalQueued' in operation and 'DiveVirusTotalRunning' in operation
