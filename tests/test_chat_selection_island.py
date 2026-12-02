"""Exercise the production selection-pill layout through a single/multiple/single transition."""
import subprocess
from pathlib import Path


def test_edit_is_inside_glass_through_layout_and_fade(tmp_path):
    root = Path('TMessagesProj/src/main/java/org/telegram/ui/ActionBar')
    menu = (root / 'ActionBarMenu.java').read_text(encoding='utf-8')
    bar = (root / 'ActionBar.java').read_text(encoding='utf-8')
    children = menu[menu.index('    private final RectF itemsBounds'):menu.index('    @Override\n    protected void onLayout')]
    start = bar.index('    protected void dispatchDraw(Canvas canvas) {\n        if (drawSectionsBackground)')
    metrics = bar[bar.index('        final int p = dp(6);', start):bar.index('        final boolean hasBackButton', start)]
    paint = bar[bar.index('        if (glassDrawableMenu != null &&', start):bar.index('        if (blurredBackground &&', start)]
    source = '''
import java.util.*;
class SelectionIslandTest {
    static final int VISIBLE=0, INVISIBLE=4, GONE=8;
    static int dp(int n) { return n; }
    static class RectF {
        float left, right;
        void setEmpty() { left=right=0; }
        boolean isEmpty() { return left>=right; }
        float width() { return right-left; }
        void union(float x,float y,float r,float b) {
            if (x>=r || y>=b) return;
            if (isEmpty()) {left=x; right=r;} else {left=Math.min(left,x); right=Math.max(right,r);}
        }
    }
    static class View {
        float x, alpha=1; int width, visibility;
        float getX(){return x;} float getY(){return 0;} int getLeft(){return (int)x;} int getTop(){return 0;}
        int getWidth(){return width;} int getHeight(){return 46;} int getVisibility(){return visibility;}
        float getAlpha(){return alpha;} float getTranslationX(){return 0;} float getTranslationY(){return 0;}
        void startViewTransition(View v){} void endViewTransition(View v){} void invalidate(){}
    }
    static class ActionBarMenuItem extends View { ActionBarMenuItem(float x){this.x=x;width=54;} }
    static class Menu extends View {
        final ArrayList<View> children=new ArrayList<>(); final View parentActionBar=new View(); boolean isActionMode;
        int getChildCount(){return children.size();} View getChildAt(int i){return children.get(i);}
        CHILDREN
    }
    static class ChatAvatarContainer extends View { boolean centered; boolean isAvatarCentered(){return centered;} }
    static class Animator { float value; float getFactor(){return value;} float getFloatValue(){return value;} }
    static class Glass {
        int left, right, alpha; boolean drawn;
        void setBounds(int l,int t,int r,int b){left=l;right=r;}
        void setAlpha(int a){alpha=a;} void setRadius(float a,float b,float c,float d){} void draw(Object c){drawn=true;}
    }
    final Menu actionMode=new Menu(), menu=new Menu(); final ChatAvatarContainer avatar=new ChatAvatarContainer();
    final Glass glassDrawableMenu=new Glass(); final Animator animatorMenuItemsWidth=new Animator(), animatorHasMenuItems=new Animator();
    boolean glassMode=true, actionModeVisible=true, hasForcedMenuWidth, hasForcedMenuMinWidth, glassOnlyBack, doNotDrawGlassMenu;
    int forcedMenuWidth=46, forcedMenuMinWidth=46; float searchFactor, glassAvatarRadius=18, glassMenuAppliedInnerRadius, glassMenuAppliedOuterRadius;
    int getWidth(){return 400;} float getActionModeFactor(){return actionMode.getAlpha();}
    ChatAvatarContainer findGlassAvatarContainer(){return avatar;} View getGlassMenuAvatarView(ChatAvatarContainer c){return c.centered?c:null;}
    boolean isMenuPillInOverlay(){return false;}
    void frame(){Object canvas=null; int t=18,b=76; glassDrawableMenu.drawn=false; METRICS PAINT }
    void contains(float left,float right){
        frame();
        if (!glassDrawableMenu.drawn || glassDrawableMenu.alpha==0 || glassDrawableMenu.left+6!=Math.floor(actionMode.x+left)
            || glassDrawableMenu.right-6!=Math.ceil(actionMode.x+right)) throw new AssertionError("wrong action island");
    }
    void exercise(boolean centered, boolean forced){
        avatar.centered=centered; avatar.x=170; avatar.width=46; menu.visibility=INVISIBLE;
        hasForcedMenuWidth=forced; doNotDrawGlassMenu=forced;
        actionMode.isActionMode=true; actionMode.x=-10; actionMode.alpha=0;
        View count=new View(); count.width=190;
        View edit=new ActionBarMenuItem(211.5f), copy=new ActionBarMenuItem(257), more=new ActionBarMenuItem(345);
        actionMode.children.addAll(List.of(count, edit, copy, more));
        edit.alpha=0; contains(211.5f,399);  // first layout, ordinary menu already hidden, width animator still at zero
        actionMode.alpha=1; edit.alpha=.5f; contains(211.5f,399);
        actionMode.startViewTransition(edit); edit.visibility=GONE; copy.x=279; contains(211.5f,399);
        actionMode.endViewTransition(edit); contains(279,399);
        edit.visibility=VISIBLE; edit.x=223; edit.alpha=0; contains(223,399);
        edit.alpha=1; actionModeVisible=false; actionMode.alpha=.3f; contains(223,399);
        actionMode.visibility=INVISIBLE; actionMode.alpha=0; animatorMenuItemsWidth.value=46; animatorHasMenuItems.value=1; frame();
        if (glassDrawableMenu.drawn==forced || (!forced && glassDrawableMenu.right!=(centered?avatar.getLeft()*2+52:400)))
            throw new AssertionError("ordinary menu not restored");
    }
    public static void main(String[] args){for(boolean c:new boolean[]{false,true})for(boolean f:new boolean[]{false,true})new SelectionIslandTest().exercise(c,f);}
}
'''.replace('CHILDREN', children).replace('METRICS', metrics).replace('PAINT', paint)
    runner = tmp_path / 'SelectionIslandTest.java'
    runner.write_text(source, encoding='utf-8')
    subprocess.run(['java', str(runner)], check=True)
