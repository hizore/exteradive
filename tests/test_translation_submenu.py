"""Execute the actual translation submenu with/without swipe-back and optional LLM."""
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TRANSLATE = ROOT / 'TMessagesProj/src/main/java/tw/nekomimi/nekogram/menu/translate'


def test_translation_submenu_has_no_separator_and_preserves_actions(tmp_path):
    sources = {
        'org/telegram/messenger/R.java': '''package org.telegram.messenger; public class R {
 public static class string { public static int Back=1,TranslateMessageLLM=2,ChangeTranslateProvider=3; }
 public static class drawable { public static int msg_arrow_back=1,magic_stick_solar=2,msg_replace_solar=3; }}''',
        'org/telegram/messenger/LocaleController.java': 'package org.telegram.messenger; public class LocaleController { public static String getString(int id) { return "text"+id; }}',
        'org/telegram/ui/ActionBar/Theme.java': 'package org.telegram.ui.ActionBar; public class Theme { public interface ResourcesProvider {} }',
        'org/telegram/ui/ActionBar/ActionBarPopupWindow.java': '''package org.telegram.ui.ActionBar; public class ActionBarPopupWindow {
 public int dismissed; public void dismiss() { dismissed++; }
 public static class ActionBarPopupWindowLayout {
 public static int FLAG_USE_SWIPEBACK=1; public boolean fit; public int gaps;
 public final java.util.List<ActionBarMenuItem.Item> items=new java.util.ArrayList<>();
 public ActionBarPopupWindowLayout(Object context,int i,Theme.ResourcesProvider p,int flag) {}
 public void setFitItems(boolean b) { fit=b; }
 }}''',
        'android/view/View.java': '''package android.view; public class View {
 public interface Click { void run(View v); } public interface LongClick { boolean run(View v); }
 public Click click;public LongClick longClick;
 public void setOnClickListener(Click c) {click=c;} public void setOnLongClickListener(LongClick c) {longClick=c;}
 public void tap() {click.run(this);} public boolean hold() {return longClick.run(this);}
 }''',
        'org/telegram/ui/ActionBar/ActionBarMenuItem.java': '''package org.telegram.ui.ActionBar; public class ActionBarMenuItem {
 public interface ActionBarMenuItemDelegate {void onItemClick(int id);}
 public static class Item extends android.view.View {public int icon;public Item(int i) {icon=i;}}
 public static Item addItem(ActionBarPopupWindow.ActionBarPopupWindowLayout l,int icon,String title,boolean b,Theme.ResourcesProvider p) {var i=new Item(icon);l.items.add(i);return i;}
 public static Item addItem(boolean a,boolean b,ActionBarPopupWindow.ActionBarPopupWindowLayout l,int icon,String title,boolean c,Theme.ResourcesProvider p) {return addItem(l,icon,title,c,p);}
 public static void addColoredGap(ActionBarPopupWindow.ActionBarPopupWindowLayout l,Theme.ResourcesProvider p) {l.gaps++;}
 }''',
        'org/telegram/ui/Components/PopupSwipeBackLayout.java': 'package org.telegram.ui.Components; public class PopupSwipeBackLayout { public int closed;public void closeForeground() {closed++;}}',
        'org/telegram/ui/ChatActivity.java': '''package org.telegram.ui; public class ChatActivity {
 public org.telegram.ui.ActionBar.ActionBarPopupWindow scrimPopupWindow;
 public Object scrimPopupWindowItems=new Object(); public Object getParentActivity() {return this;}
 }''',
        'kotlin/Unit.java': 'package kotlin; public class Unit {public static Unit INSTANCE=new Unit();}',
        'tw/nekomimi/nekogram/llm/LlmConfig.java': 'package tw.nekomimi.nekogram.llm; public class LlmConfig {public static boolean available,defaultProvider;public static boolean isLLMTranslatorAvailable() {return available;}public static boolean llmIsDefaultProvider() {return defaultProvider;}}',
        'tw/nekomimi/nekogram/translate/Translator.java': '''package tw.nekomimi.nekogram.translate; public class Translator {
 public static int providerLLMTranslator=10; public static int selected=7;
 public static void showProviderSelect(android.view.View view,java.util.function.Function<Integer,kotlin.Unit> callback) {callback.apply(selected);}
 public static void showTargetLangSelect(android.view.View view,java.util.function.Function<java.util.Locale,kotlin.Unit> callback) {callback.apply(java.util.Locale.ENGLISH);}
 }''',
        'tw/nekomimi/nekogram/parts/MessageTransKt.java': '''package tw.nekomimi.nekogram.parts; public class MessageTransKt {
 public static int translated;public static java.util.Locale locale;
 public static void translateMessages(org.telegram.ui.ChatActivity fragment,int provider) {translated=provider;}
 public static void translateMessages(org.telegram.ui.ChatActivity fragment,java.util.Locale l,int provider) {translated=provider;locale=l;}
 }''',
        'PopupTest.java': '''import org.telegram.ui.*;import org.telegram.ui.ActionBar.*;import org.telegram.ui.Components.*;
import tw.nekomimi.nekogram.menu.translate.*;import tw.nekomimi.nekogram.llm.*;import tw.nekomimi.nekogram.parts.*;
class PopupTest {
 static void check(boolean b) {if(!b) throw new AssertionError();}
 public static void main(String[] args) {
 for(boolean swipe:new boolean[]{false,true}) for(boolean llm:new boolean[]{false,true}) for(boolean normal:new boolean[]{false,true}) {
  var fragment=new ChatActivity();var parent=new ActionBarPopupWindow();fragment.scrimPopupWindow=parent;
  var back=swipe?new PopupSwipeBackLayout():null;int[] selected={0};
  LlmConfig.available=llm;LlmConfig.defaultProvider=!normal;
  var popup=new TranslatePopupWrapper(fragment,back,id->selected[0]=id,null).windowLayout;
  check(popup.fit && popup.gaps==0);
  check(popup.items.size()==1+(swipe?1:0)+(llm&&normal?1:0));
  if(swipe) {popup.items.get(0).tap();check(back.closed==1);}
  var change=popup.items.get(popup.items.size()-1);change.tap();
  check(MessageTransKt.translated==7 && fragment.scrimPopupWindow==null && fragment.scrimPopupWindowItems==null && parent.dismissed==1);
  if(llm&&normal) {
   var item=popup.items.get(swipe?1:0);item.tap();check(selected[0]==TranslateItem.ID_TRANSLATE_LLM);
   fragment.scrimPopupWindow=parent;fragment.scrimPopupWindowItems=new Object();
   check(item.hold());check(MessageTransKt.translated==10 && MessageTransKt.locale==java.util.Locale.ENGLISH);
   check(fragment.scrimPopupWindow==null && fragment.scrimPopupWindowItems==null && parent.dismissed==2);
  }
 }
 }}''',
    }
    for filename in ['TranslateItem.java', 'TranslatePopupWrapper.java']:
        sources['tw/nekomimi/nekogram/menu/translate/' + filename] = (TRANSLATE / filename).read_text('utf-8')
    for name, text in sources.items():
        path = tmp_path / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding='utf-8')
    for command in [['javac', '-encoding', 'UTF-8', '-d', str(tmp_path), *[str(tmp_path / n) for n in sources]],
                    ['java', '-cp', str(tmp_path), 'PopupTest']]:
        result = subprocess.run(command, capture_output=True, text=True)
        assert result.returncode == 0, result.stdout + result.stderr
