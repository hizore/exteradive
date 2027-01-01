"""Run the actual chat action-button binding and recoloring methods on a JVM."""
from test_client_1350_regressions import method
from test_chat_profile_transition_frames import UI, run_java


def test_chat_action_icons_survive_binding_replacement_and_theme_changes(tmp_path):
    source = (UI / 'Components/chat/layouts/ChatActivityActionsButtonsLayout.java').read_text('utf-8')
    methods = '\n'.join(method(source, signature) for signature in [
        'private void setButtonTextAndIcon(', 'private void applyColors(',
        'protected void dispatchDraw(', 'public void updateColors()',
    ])
    run_java(tmp_path, 'ChatActionIcons', r'''
class Parent {
    int frames;
    protected void dispatchDraw(ChatActionIcons.Canvas c) { frames++; }
}
class ChatActionIcons extends Parent {
    static class Canvas {}
    static class DrawableRes {}
    static class Drawable {
        int color;
        Drawable mutate() { return this; }
        void setColorFilter(PorterDuffColorFilter f) { color=f.color; }
    }
    static class PorterDuff { enum Mode { MULTIPLY } }
    static class PorterDuffColorFilter {
        int color;
        PorterDuffColorFilter(int c, PorterDuff.Mode m) { color=c; }
    }
    static class TextView {
        String text;
        int color;
        Drawable left, right;
        void setText(String v) { text=v; }
        void setTextColor(int v) { color=v; }
        void setCompoundDrawablesWithIntrinsicBounds(Drawable l,Drawable t,Drawable r,Drawable b) {
            left=l; right=r;
        }
    }
    static class Button { int updates; void updateColors() { updates++; } }
    static class ButtonHolder {
        TextView textView=new TextView();
        Drawable icon;
        Button button=new Button();
    }
    static class Resources { Drawable getDrawable(int id) { return new Drawable(); } }
    Resources getContext() { return new Resources(); }
    // Android Context.getResources returns Resources. Keep both calls in the production expression.
    static class Theme {
        static final int key_glass_defaultText=1, key_glass_defaultIcon=2,
            key_windowBackgroundWhiteBlackText=3;
        static boolean compact, dark;
        static class ResourcesProvider { boolean isDark() { return dark; } }
        static int getColor(int key,ResourcesProvider p) { return key+(dark?100:0); }
        static boolean isCompactMode(ResourcesProvider p) { return compact; }
        static boolean isCurrentThemeDark() { return dark; }
    }
    Theme.ResourcesProvider resourcesProvider;
    ButtonHolder replyButton=new ButtonHolder(),forwardButton=new ButtonHolder();
    Boolean appliedDark;
    boolean appliedCompact;
    METHODS
    static void check(boolean b) { if(!b) throw new AssertionError(); }
    void bind(ButtonHolder h,String label,int icon,boolean left) {
        setButtonTextAndIcon(h,label,icon,left);
        check(label.equals(h.textView.text));
        check((icon==0)==(h.icon==null));
        check(h.textView.left==(left?h.icon:null));
        check(h.textView.right==(left?null:h.icon));
        verify(h);
    }
    void verify(ButtonHolder h) {
        int text=Theme.getColor(Theme.compact?3:1,resourcesProvider);
        int icon=Theme.getColor(Theme.compact?3:2,resourcesProvider);
        check(h.textView.color==text);
        if(h.icon!=null) check(h.icon.color==icon);
    }
    public static void main(String[] args) {
        ChatActionIcons layout=new ChatActionIcons();
        layout.setButtonTextAndIcon(null,"ignored",1,false);
        ButtonHolder unbound=new ButtonHolder(); unbound.textView=null;
        layout.setButtonTextAndIcon(unbound,"ignored",1,false);
        layout.setButtonTextAndIcon(layout.replyButton,"Reply",1,false);
        layout.setButtonTextAndIcon(layout.forwardButton,"Forward",2,true);
        layout.dispatchDraw(new Canvas());
        for(boolean provider:new boolean[]{false,true}) {
            layout.resourcesProvider=provider?new Theme.ResourcesProvider():null;
            for(boolean dark:new boolean[]{false,true,false}) {
                Theme.dark=dark;
                for(boolean compact:new boolean[]{false,true,false}) {
                    Theme.compact=compact;
                    layout.bind(layout.replyButton,"Reply",1,false);
                    layout.bind(layout.forwardButton,"Forward",2,true);
                    layout.dispatchDraw(new Canvas());
                    layout.verify(layout.replyButton); layout.verify(layout.forwardButton);
                    Drawable previous=layout.replyButton.icon;
                    layout.bind(layout.replyButton,"Saved",3,true);
                    check(previous!=layout.replyButton.icon);
                    previous.color=-1;
                    layout.updateColors();
                    check(previous.color==-1); layout.verify(layout.replyButton);
                    layout.bind(layout.replyButton,"Text only",0,false);
                    layout.updateColors(); layout.dispatchDraw(new Canvas());
                    layout.verify(layout.replyButton);
                    layout.bind(layout.replyButton,"Reply",1,false);
                    Theme.dark=!dark; Theme.compact=!compact;
                    layout.dispatchDraw(new Canvas());
                    layout.verify(layout.replyButton); layout.verify(layout.forwardButton);
                    Theme.dark=dark;
                }
            }
        }
        check(layout.frames>0 && layout.replyButton.button.updates>0);
    }
}
'''.replace('METHODS', methods.replace('@DrawableRes ', ''))
       .replace('static class Resources {', 'static class Resources { Resources getResources() { return this; }'))
