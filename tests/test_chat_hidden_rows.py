"""Exercise the adapter paths from the reported hidden-row scrolling crash."""
import re
from pathlib import Path

from test_chat_profile_transition_frames import run_java
from test_client_1350_regressions import method

JAVA = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"


def test_hidden_messages_dates_and_unread_rows_use_valid_cell_types(tmp_path):
    source = (JAVA / "org/telegram/ui/ChatActivity.java").read_text("utf-8")
    adapter = source[source.index("public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType)"):]
    get_type = method(adapter, "public int getItemViewType(int position)")
    enum = (JAVA / "org/telegram/ui/Cells/Messages/ChatItemType.java").read_text("utf-8")
    enum = re.sub(r"^(?:package|import) [^\n]+\n", "", enum, flags=re.M)
    enum = enum.replace("public enum ChatItemType", "enum ChatItemType").replace("@NonNull", "")
    run_java(tmp_path, "ChatActivity", r"""
import java.util.*;
ENUM
class MessageObject {
    static final int TYPE_SUGGEST_BIRTHDAY=1, TYPE_ACTION_PHOTO=2;
    int type;
    ChatItemType contentType=ChatItemType.MESSAGE;
    boolean isDateObject, hidden;
    Owner messageOwner;
    static class Owner { Object action; }
}
class TLGen_MessageAction_messageActionGramTransfer {}
class TLGen_MessageAction_messageActionSuggestedPostApproval {}
class StarGiftUniqueActionLayout { static boolean has(MessageObject m) { return false; } }
class GiftCardActionLayout { static boolean has(MessageObject m) { return false; } }
class OfferCardActionLayout { static boolean has(MessageObject m) { return false; } }
class NoticeCardActionLayout { static boolean has(MessageObject m) { return false; } }
class ChatActivity {
    ArrayList<MessageObject> messages=new ArrayList<>();
    class Adapter {
        boolean isFrozen, isFiltered, clearing;
        ArrayList<MessageObject> frozenMessages=new ArrayList<>(), filteredMessages=new ArrayList<>();
        int messagesStartRow=10, messagesEndRow=10;
        int hintRow=0, hintRow2=1, botInfoEmptyRow=2, botInfoRow=3, userInfoRow=4,
            userNameTimeRow=5, userPhotoTimeRow=6, botForumStartThreadRow=7;
        boolean isClearingHistory() { return clearing; }
        boolean areFiltersActive() { return true; }
        boolean isHiddenByFilters(MessageObject m, boolean filters) { return m==null || m.hidden; }
        boolean hasVisibleMessagesOfDay(ArrayList<MessageObject> all, int at, boolean filters) {
            for (int i=at-1;i>=0;i--) if(all.get(i)!=null && !all.get(i).hidden && all.get(i).contentType==ChatItemType.MESSAGE) return true;
            return false;
        }
        METHOD
    }
    static void check(boolean b) { if (!b) throw new AssertionError(); }
    static MessageObject message(ChatItemType type, boolean hidden, boolean date) {
        MessageObject m=new MessageObject(); m.contentType=type; m.hidden=hidden; m.isDateObject=date; return m;
    }
    public static void main(String[] args) {
        ChatActivity chat=new ChatActivity();
        Adapter a=chat.new Adapter();
        for(int mode=0;mode<3;mode++) {
            a.isFrozen=mode==1; a.isFiltered=mode==2;
            ArrayList<MessageObject> list=mode==1?a.frozenMessages:mode==2?a.filteredMessages:chat.messages;
            list.add(null);
            list.add(message(ChatItemType.MESSAGE,true,false));
            list.add(message(ChatItemType.UNREAD,false,false));
            list.add(message(ChatItemType.ACTION,false,true));
            list.add(message(ChatItemType.MESSAGE,false,false));
            list.add(message(ChatItemType.UNREAD,false,false));
            list.add(message(ChatItemType.ACTION,false,true));
            a.messagesEndRow=a.messagesStartRow+list.size();
            for(int i=0;i<list.size();i++) {
                int type=a.getItemViewType(a.messagesStartRow+i);
                ChatItemType actual=ChatItemType.of(type);
                check(actual==(i<4?ChatItemType.HIDDEN:i==4?ChatItemType.MESSAGE:i==5?ChatItemType.UNREAD:ChatItemType.ACTION));
            }
            check(ChatItemType.of(a.getItemViewType(0))==ChatItemType.ACTION);
            check(ChatItemType.of(a.getItemViewType(3))==ChatItemType.BOT_INFO);
            check(ChatItemType.of(a.getItemViewType(100))==ChatItemType.LOADING);
        }
        for(ChatItemType type:ChatItemType.values()) check(ChatItemType.of(type.viewType())==type);
    }
}
""".replace("ENUM",enum).replace("METHOD",get_type))
    create = method(adapter, "public RecyclerView.ViewHolder onCreateViewHolder(")
    assert "else if (type == ChatItemType.HIDDEN)" in create
    assert "view = new DummyView(mContext);" in create
