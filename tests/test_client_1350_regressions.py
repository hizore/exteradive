"""Exercise the migrated gallery and settings code with lightweight JVM fixtures."""
import re
import xml.etree.ElementTree as ET
from pathlib import Path

from test_chat_profile_transition_frames import run_java

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "TMessagesProj/src/main/java"
GALLERY = JAVA / "org/telegram/ui/Components/ChatAttachAlertPhotoLayout.java"
OTHER = JAVA / "app/exteraless/settings/OpenExteraOtherActivity.java"


def method(source, signature):
    start = source.index(signature)
    pos = source.index("{", start)
    depth = 1
    end = pos + 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]


def test_hidden_camera_never_creates_an_unbound_photo_or_changes_its_index(tmp_path):
    source = GALLERY.read_text(encoding="utf-8")
    adapter = source[source.index("private class PhotoAttachAdapter"):]
    methods = "\n".join(method(adapter, sig) for sig in [
        "private boolean hasCameraRow()", "private int gridPositionOf(",
        "int photoIndexOf(", "public int getItemCount()", "public int getItemViewType(",
    ])
    run_java(tmp_path, "GalleryPositions", r"""
import java.util.*;
class GalleryPositions {
    static final int VIEW_TYPE_EMPTY=6, VIEW_TYPE_CAMERA_PERMISSION_BUTTON=7,
        VIEW_TYPE_CELL_PERMISSION=3, VIEW_TYPE_AVATAR_CONSTRUCTOR=4;
    boolean mediaEnabled=true, noGalleryPermissions, noCameraPermissions,
        showAvatarConstructor, hideCamera;
    int itemsPerRow=3;
    static class Album { int[] items; Album(int n) { items=new int[n]; } }
    Album galleryAlbumEntry, selectedAlbumEntry;
    ArrayList<Object> cameraPhotos=new ArrayList<>();
    Adapter adapter;
    boolean showCameraTile() { return !hideCamera || noCameraPermissions; }
    class Adapter {
        boolean needCamera, hasCamera, hasCameraSpaceRow;
        int photosStartRow, photosEndRow, itemsCount;
        Adapter(boolean camera) { needCamera=camera; }
        METHODS
    }
    static void check(boolean result) { if (!result) throw new AssertionError(); }
    void exercise(int bits, int photos, int taken, int columns) {
        hideCamera=(bits&1)!=0; noCameraPermissions=(bits&2)!=0;
        boolean gallery=(bits&4)!=0;
        showAvatarConstructor=(bits&8)!=0;
        boolean needCamera=(bits&16)!=0, main=(bits&32)!=0;
        itemsPerRow=columns;
        galleryAlbumEntry=new Album(photos);
        selectedAlbumEntry=gallery?galleryAlbumEntry:new Album(photos);
        cameraPhotos.clear(); for(int i=0;i<taken;i++) cameraPhotos.add(new Object());
        Adapter tested=new Adapter(needCamera);
        adapter=main?tested:new Adapter(true);
        int count=tested.getItemCount(), seen=0, cameras=0, avatars=0;
        for(int position=0;position<count;position++) {
            int type=tested.getItemViewType(position);
            if(type==0) {
                int index=tested.photoIndexOf(position);
                check(index==seen++);
                check(index>=0 && index<photos+taken);
            } else if(type==1 || type==VIEW_TYPE_CAMERA_PERMISSION_BUTTON) cameras++;
            else if(type==VIEW_TYPE_AVATAR_CONSTRUCTOR) avatars++;
        }
        check(seen==photos+taken);
        check(cameras==((needCamera&&gallery&&showCameraTile())?1:0));
        check(avatars==(showAvatarConstructor?1:0));
        if(!noCameraPermissions) {
            int first=tested.gridPositionOf(0);
            if(photos+taken>0) check(tested.photoIndexOf(first)==0);
        }
    }
    public static void main(String[] args) {
        GalleryPositions t=new GalleryPositions();
        for(int bits=0;bits<64;bits++) for(int photos:new int[]{0,1,2,4,15,100})
            for(int taken:new int[]{0,1,3}) for(int columns:new int[]{2,3,4,6})
                t.exercise(bits,photos,taken,columns);
    }
}
""".replace("METHODS", methods))


def test_reordering_and_viewer_checks_use_the_bound_photo_even_without_a_tag(tmp_path):
    source = GALLERY.read_text(encoding="utf-8")
    indices = method(source, "protected void updateCheckedPhotoIndices()")
    assert "getTag()" not in indices
    provider = method(source, "public int setPhotoChecked(")
    assert "(Integer) view.getTag()" not in provider
    assert provider.count("getPhotoEntry() == photoEntry") == 2
    run_java(tmp_path, "GallerySelection", r"""
import java.util.*;
class GallerySelection {
    static class ChatActivity {}
    static class Alert { Object baseFragment=new ChatActivity(); }
    static class View {}
    static class MediaController { static class PhotoEntry {
        int imageId; PhotoEntry(int id) { imageId=id; }
    }}
    static class PhotoAttachPhotoCell extends View {
        MediaController.PhotoEntry photo; int number=-99;
        PhotoAttachPhotoCell(MediaController.PhotoEntry photo) { this.photo=photo; }
        MediaController.PhotoEntry getPhotoEntry() { return photo; }
        void setNum(int num) { number=num; }
        Object getTag() { throw new AssertionError("No index tag on transient cells"); }
    }
    static class Grid {
        ArrayList<View> children=new ArrayList<>();
        int getChildCount() { return children.size(); }
        View getChildAt(int index) { return children.get(index); }
    }
    Alert parentAlert=new Alert(); Grid gridView=new Grid(), cameraPhotoRecyclerView=new Grid();
    ArrayList<Integer> selectedPhotosOrder=new ArrayList<>();
    METHOD
    public static void main(String[] args) {
        GallerySelection t=new GallerySelection();
        var one=new PhotoAttachPhotoCell(new MediaController.PhotoEntry(1));
        var two=new PhotoAttachPhotoCell(new MediaController.PhotoEntry(2));
        var empty=new PhotoAttachPhotoCell(null);
        t.gridView.children.addAll(List.of(one,empty,new View()));
        t.cameraPhotoRecyclerView.children.add(two);
        t.selectedPhotosOrder.addAll(List.of(2,1)); t.updateCheckedPhotoIndices();
        if(one.number!=1 || two.number!=0) throw new AssertionError();
        t.selectedPhotosOrder.remove(Integer.valueOf(1)); t.updateCheckedPhotoIndices();
        if(one.number!=-1 || two.number!=0) throw new AssertionError();
    }
}
""".replace("METHOD", indices))


def test_every_visible_diagnostics_row_has_one_position_a_type_and_text(tmp_path):
    source = OTHER.read_text(encoding="utf-8")
    rows = re.findall(r"private int (\w+Row)\s*(?:=\s*-1)?;", source)
    update = method(source, "protected void updateRows()")
    adapter = source[source.index("private class ListAdapter"):]
    bind = method(adapter, "public void onBindViewHolder(")
    view_type = method(adapter, "public int getItemViewType(")
    resource_classes = []
    for kind in ("string", "drawable"):
        names = sorted(set(re.findall(r"R\."+kind+r"\.(\w+)", bind)))
        resource_classes.append("static class "+kind+" {"+"".join(
            f"static final int {name}={index+1};" for index,name in enumerate(names))+"}")
    theme_names = sorted(set(re.findall(r"Theme\.(key_\w+)", bind)))
    theme = "static class Theme {"+"".join(f"static final int {n}=1;" for n in theme_names)+r"""
        static Object getThemedDrawable(Object c,int d,int k) {return null;}}
"""
    harness = r"""
import java.util.*;
class DiagnosticsRows extends SettingsBase {
    static final int TYPE_HEADER=1, TYPE_CHECK=2, TYPE_TEXT=3, TYPE_INFO_PRIVACY=4, TYPE_SHADOW=5;
    static class R { RESOURCES }
    THEME
    FIELDS
    boolean sensitiveEnabled,sensitiveCanChange;
    static String getString(int id) {return "string-"+id;}
    static class Config {boolean Bool(){return false;}}
    static class NekoConfig { static Config localPremium=new Config(), unlimitedPinnedDialogs=new Config(); }
    static class NaConfig { static NaConfig INSTANCE=new NaConfig();
        Config getNoiseSuppressAndVoiceEnhance(){return new Config();}
        Config getEnhancedVideoBitrate(){return new Config();}}
    static class GeneralConfig {
        static boolean crashReports(){return false;} static boolean contentCapture(){return false;}
        static boolean noBlurMedia(){return false;} static Config showNagramSettings=new Config();}
    static class Cell {
        String text; void setText(String s){text=s;} void setText(String s,boolean d){text=s;}
        void setTextAndCheck(String s,boolean c,boolean d){text=s;}
        void setTextAndValueAndCheck(String s,String v,boolean c,boolean d,boolean m){text=s;}
        void setTextAndIcon(String s,int i,boolean d){text=s;}
        void setIcon(int i){} void setEnabled(boolean e,Object a){}
        void setColors(int a,int b){} void setBackground(Object o){}
    }
    static class HeaderCell extends Cell {} static class TextCheckCell extends Cell {}
    static class TextCell extends Cell {} static class TextInfoPrivacyCell extends Cell {}
    static class RecyclerView {static class ViewHolder {
        Cell itemView; int type; ViewHolder(Cell c,int t){itemView=c;type=t;}
        int getItemViewType(){return type;}}}
    UPDATE
    class Adapter {
        Object mContext;
        TYPE
        BIND
    }
    void verify() throws Exception {
        HashSet<Integer> positions=new HashSet<>();
        for(String name:new String[]{ROW_NAMES}) {
            var field=DiagnosticsRows.class.getDeclaredField(name);
            int value=field.getInt(this);
            if(value>=0 && !positions.add(value)) throw new AssertionError("Duplicate row "+name);
        }
        if(positions.size()!=rowCount) throw new AssertionError("Unreachable row");
        Adapter a=new Adapter(); Map<Integer,Cell> recycled=new HashMap<>();
        for(int pass=0;pass<3;pass++) for(int i=0;i<rowCount;i++) {
            int position=pass==1?rowCount-1-i:i, type=a.getItemViewType(position);
            Cell c=recycled.get(type);
            if(c==null) { c=switch(type) {
                case TYPE_HEADER -> new HeaderCell(); case TYPE_CHECK -> new TextCheckCell();
                case TYPE_TEXT -> new TextCell(); case TYPE_INFO_PRIVACY -> new TextInfoPrivacyCell();
                case TYPE_SHADOW -> new Cell(); default -> throw new AssertionError("Unknown type");};
                recycled.put(type,c);
            }
            c.text=null;
            a.onBindViewHolder(new RecyclerView.ViewHolder(c,type),position,false);
            if(type!=TYPE_SHADOW && type!=TYPE_INFO_PRIVACY && (c.text==null || c.text.isBlank()))
                throw new AssertionError("Blank row "+position+", type "+type);
        }
    }
    public static void main(String[] args) throws Exception {
        var t=new DiagnosticsRows();
        for(int i=0;i<3;i++){t.updateRows();t.verify();}
    }
}
class SettingsBase {
    int rowCount; HashSet<String> names=new HashSet<>();
    protected void updateRows(){rowCount=0;names.clear();}
    int addRow(String... keys) {
        if(keys.length>0 && !names.add(keys[0])) throw new AssertionError("Duplicate key "+keys[0]);
        return rowCount++;
    }
}
"""
    for key,value in {
        "RESOURCES":"\n".join(resource_classes), "THEME":theme,
        "FIELDS":"\n".join(f"int {name}=-1;" for name in rows),
        "UPDATE":update, "TYPE":view_type, "BIND":bind,
        "ROW_NAMES":",".join('"'+name+'"' for name in rows),
    }.items():
        harness = re.sub(r"\b"+key+r"\b", lambda match: value, harness)
    run_java(tmp_path,"DiagnosticsRows",harness)


def test_crash_title_and_application_name_use_exteradive_in_every_bundled_locale():
    found=0
    for path in (ROOT/"TMessagesProj/src/main/res").glob("values*/*.xml"):
        if not any(key in path.read_text(encoding="utf-8") for key in ('name="OECrashTitle"','name="AppName"','name="NagramX"')):
            continue
        for item in ET.parse(path).getroot().findall("string"):
            if item.get("name") in {"OECrashTitle","AppName","NagramX"}:
                assert "exteradive" in (item.text or ""), str(path)
                assert "exteraless" not in (item.text or ""), str(path)
                found+=1
    assert found>=15
