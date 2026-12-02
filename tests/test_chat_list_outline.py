"""A list-drawn ripple must stay inside the bound row, even when the list scrolls or reuses it."""
from pathlib import Path
import subprocess


def test_press_follows_connected_card_through_scroll_and_rebind(tmp_path):
    src = Path('TMessagesProj/src/main/java')
    ui = src / 'org/telegram/ui'

    def method(file, signature, indent=4):
        text = (ui / file).read_text(encoding='utf-8')
        start = text.index(' ' * indent + signature)
        end = text.index('\n' + ' ' * indent + '}', start)
        return text[start:end + indent + 2]

    # Record the round rect issued to Android and the matrix at clip time in the parent canvas.
    path = tmp_path / 'Path.java'
    path.write_text('''package android.graphics;
public class Path {
    public enum Direction { CW }
    public int contours; public float left,top,right,bottom,upper,lower;
    public void rewind(){contours=0;}
    public void addRoundRect(float l,float t,float r,float b,float[] radii,Direction dir){
        contours++; left=l; top=t; right=r; bottom=b; upper=radii[0]; lower=radii[4];
    }
}''', encoding='utf-8')
    runner = tmp_path / 'PressTest.java'
    java = '''
import android.graphics.Path;
import app.exteraless.appearance.Md3ChatListStyle;
import app.exteraless.appearance.Md3ChatListStyle.Shape;
class PressTest {
    static class AndroidUtilities { static float density=1.5f; }
    static class Rect {
        int left,top,right,bottom;
        void set(int l,int t,int r,int b){left=l; top=t; right=r; bottom=b;}
        boolean isEmpty(){return right<=left || bottom<=top;}
    }
    static class Drawable {
        Rect bounds=new Rect(); Rect getBounds(){return bounds;}
        void setBounds(int l,int t,int r,int b){bounds.set(l,t,r,b);}
        void setBounds(Rect r){setBounds(r.left,r.top,r.right,r.bottom);} void setAlpha(int a){}
    }
    static class Canvas {
        float x,y,clipX,clipY; Path clip;
        void save(){} void restore(){x=y=0;}
        void translate(float dx,float dy){x+=dx; y+=dy;}
        void clipPath(Path p){clip=p; clipX=x; clipY=y;}
    }
    static class View {
        int l=9,t=106,w=360,h=76; float dy;
        int getLeft(){return l;} int getTop(){return t;} int getRight(){return l+w;} int getBottom(){return t+h;}
        float getX(){return l;} float getY(){return t+dy;} float getAlpha(){return 1;}
        int getMeasuredWidth(){return w;} int getMeasuredHeight(){return h;}
    }
    static class DialogCell extends View {
        Shape chatListShape=Shape.FIRST; Md3ChatListStyle.Outline chatListOutline=new Md3ChatListStyle.Outline();
        float rightFragmentOpenedProgress; CELL_OUTLINE
    }
    DialogCell row=new DialogCell(); View selectorView=row; int translateSelector=-1,selectorPosition=7;
    Rect selectorRect=new Rect(); Drawable selectorDrawable=new Drawable();
    static class SelectionAdapter {int getSelectionBottomPadding(View v){return 0;}}
    Object getAdapter(){return null;} java.util.function.Consumer<Canvas> selectorTransformer;
    LIST_OUTLINE
    DRAW
    void drawSelector(Canvas canvas){
        Path p=canvas.clip;
        if (row.chatListShape==Shape.NONE || row.rightFragmentOpenedProgress!=0) {
            if(p!=null) throw new AssertionError("stale mask on classic/collapsed row");
            return;
        }
        if(p==null || p.contours!=1 || p.left<=0 || p.top<=0 || p.bottom>=row.h || p.right!=row.w-p.left)
            throw new AssertionError("ripple outside the card gutters or stale dimensions");
        if(canvas.clipX!=row.getX() || canvas.clipY!=row.getY()
            || canvas.x+selectorDrawable.bounds.left!=canvas.clipX || canvas.y+selectorDrawable.bounds.top!=canvas.clipY)
            throw new AssertionError("ripple mask and row are in different coordinate spaces");
        if((row.chatListShape==Shape.FIRST && p.upper<=p.lower) || (row.chatListShape==Shape.LAST && p.upper>=p.lower))
            throw new AssertionError("stale corners after rebind");
    }
    void press(){selectorRect.set(row.l,row.t,row.l+row.w,row.t+row.h); drawSelectors2(new Canvas());}
    public static void main(String[] args){
        PressTest t=new PressTest(); t.press(); t.row.t=-19; t.press();
        t.translateSelector=-2; t.row.dy=13.5f; t.row.w=620; t.row.chatListShape=Shape.LAST; t.press();
        t.row.rightFragmentOpenedProgress=.5f; t.press();
        t.row.rightFragmentOpenedProgress=0; t.row.chatListShape=Shape.NONE; t.press();
    }
}'''.replace('CELL_OUTLINE', method('Cells/DialogCell.java', 'public Path getChatListOutline()'))
    java = java.replace('LIST_OUTLINE', method('DialogsActivity.java', 'protected Path getSelectorOutline(', 8))
    java = java.replace('DRAW', method('Components/RecyclerListView.java', 'private void drawSelectors2('))
    runner.write_text(java, encoding='utf-8')
    subprocess.run(['javac', '-d', str(tmp_path), str(path),
                    str(src / 'app/exteraless/appearance/Md3ChatListStyle.java'), str(runner)], check=True)
    subprocess.run(['java', '-cp', str(tmp_path), 'PressTest'], check=True)
