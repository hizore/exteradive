"""Exercise the actual dialog caption branch with saved voice/round transcriptions."""
from pathlib import Path

import pytest

from test_client_1350_regressions import method
from test_chat_profile_transition_frames import run_java

JAVA = Path(__file__).resolve().parents[1] / 'TMessagesProj/src/main/java'
CELL = JAVA / 'org/telegram/ui/Cells/DialogCell.java'
OBJECT = JAVA / 'org/telegram/messenger/MessageObject.java'


@pytest.mark.parametrize('broken', [True, False], ids=['reproduce-null-caption', 'saved-transcription-preview'])
def test_saved_transcriptions_in_dialog_caption_branch(tmp_path, broken):
    source = CELL.read_text('utf-8')
    if broken:
        source = source.replace(
            'CharSequence mess = MessageHelper.zalgoFilter(previewText.toString());',
            'CharSequence mess = MessageHelper.zalgoFilter(message.caption.toString());',
        )
    signature = 'if (captionMessage != null && (captionMessage.caption != null || captionMessage.hasSavedTranscription()))'
    # Execute the unchanged production branch, retaining formatting and highlighting.
    branch = method(source, signature)
    preview = '''SpannableStringBuilder preview(int messageFormatType, CharSequence messageNameString, boolean applyThumbs) {
        MessageObject captionMessage=getCaptionMessage();
        SpannableStringBuilder stringBuilder;
        BRANCH else { stringBuilder=new SpannableStringBuilder(); }
        return stringBuilder;
    }'''.replace('BRANCH', branch)
    obj = OBJECT.read_text('utf-8')
    methods = '\n'.join(method(source, s) for s in ['private MessageObject getCaptionMessage()', 'private SpannableStringBuilder formatInternal('])
    predicates = '\n'.join(method(obj, s) for s in ['public static boolean hasSavedTranscription(TLRPC.Message message)', 'public boolean hasSavedTranscription()'])
    harness = HARNESS.replace('METHODS', methods + '\n' + preview).replace('PREDICATES', predicates).replace('BROKEN', str(broken).lower())
    run_java(tmp_path, 'DialogCaptionCheck', harness)


HARNESS = r'''
import java.util.*;
class DialogCaptionCheck {
    static class TextUtils {
        static boolean isEmpty(CharSequence s) { return s==null || s.length()==0; }
    }
    static class SpannableStringBuilder implements CharSequence {
        final StringBuilder value=new StringBuilder();
        SpannableStringBuilder() {}
        SpannableStringBuilder(CharSequence s) { append(s); }
        SpannableStringBuilder append(CharSequence s) { value.append(s); return this; }
        public int length(){return value.length();}
        public char charAt(int i){return value.charAt(i);}
        public CharSequence subSequence(int a,int b){return value.subSequence(a,b);}
        public String toString(){return value.toString();}
    }
    static class SpannableString extends SpannableStringBuilder {
        SpannableString(CharSequence s){super(s);}
    }
    static class TLRPC {
        static class Message {
            boolean transcribed;
            int kind;
            String message,voiceTranscription;
            List<Object> entities=new ArrayList<>();
        }
    }
    static class MessageObject {
        TLRPC.Message messageOwner=new TLRPC.Message();
        CharSequence caption,messageTrimmedToHighlight;
        boolean messageTrimmedToHighlightCut;
        ArrayList<String> highlightedWords=new ArrayList<>();
        int spoiled;
        PREDICATES
        static boolean isVoiceMessage(TLRPC.Message m){return m.kind==1;}
        static boolean isRoundVideoMessage(TLRPC.Message m){return m.kind==2;}
        boolean isVoice(){return isVoiceMessage(messageOwner);}
        boolean isVideo(){return messageOwner.kind==3;}
        boolean isMusic(){return messageOwner.kind==4;}
        boolean isPhoto(){return messageOwner.kind==5;}
        boolean hasHighlightedWords(){return !highlightedWords.isEmpty();}
        void spoilLoginCode(){spoiled++;}
    }
    static class Paint { float measureText(String s){return s.length();} Object getFontMetricsInt(){return new Object();} }
    static class Bool { boolean value; boolean Bool(){return value;} }
    static class NekoConfig { static final Bool showSpoilersDirectly=new Bool(); }
    static class TextStyleSpan { static final int FLAG_STYLE_SPOILER=1,FLAG_STYLE_STRIKE=2; }
    static class MediaDataController {
        static CharSequence styled;
        static int animations,flags;
        static void addTextStyleRuns(Object entities,CharSequence text,SpannableString out,int mask){styled=text;flags=mask;}
        static void addAnimatedEmojiSpans(Object entities,SpannableString out,Object font){animations++;}
    }
    static class MessageHelper {
        static String filtered;
        static CharSequence zalgoFilter(String s){filtered=s;return s;}
    }
    static class AndroidUtilities {
        static CharSequence replaceNewLines(CharSequence s){return s.toString().replace('\n',' ');}
        static CharSequence ellipsizeCenterEnd(CharSequence s,String query,int width,Paint p,int max){return s;}
    }
    MessageObject message;
    ArrayList<MessageObject> groupMessages;
    boolean needEmoji,hasNameInMessage;
    int messagePaddingStart;
    Paint currentMessagePaint=new Paint();
    int thumbCalls;
    int getMeasuredWidth(){return 400;}
    int dp(int v){return v;}
    CharSequence applyThumbs(CharSequence s){thumbCalls++;return new SpannableStringBuilder("[thumb]").append(s);}
    METHODS
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static MessageObject saved(int kind,String text) {
        MessageObject m=new MessageObject();m.messageOwner.kind=kind;m.messageOwner.transcribed=true;
        m.messageOwner.message=text;m.messageOwner.voiceTranscription="different local transcript";
        return m;
    }
    String show(MessageObject m){message=m;return preview(4,"Alice",false).toString();}
    public static void main(String[] args) {
        DialogCaptionCheck c=new DialogCaptionCheck();
        MessageObject voice=saved(1,"saved voice transcript");
        if(BROKEN) {
            try { c.show(voice); throw new AssertionError("expected the reported crash"); }
            catch(NullPointerException expected) {
                check(Arrays.stream(expected.getStackTrace()).anyMatch(f->f.getMethodName().equals("preview")),"exception must originate in production preview branch");
                System.out.println("PASS reproduced saved-transcription null caption crash");
            }
            return;
        }
        for(int kind:new int[]{1,2}) {
            MessageObject m=saved(kind,"saved transcript\nsecond line");
            check(c.show(m).equals("saved transcript second line"),"must show saved message text");
            check(m.caption==null && m.messageOwner.voiceTranscription.equals("different local transcript"),"must retain message data");
            check(MessageHelper.filtered.equals(m.messageOwner.message),"saved text must pass through Zalgo filter");
            m.caption="stale caption";
            check(c.show(m).equals("saved transcript second line"),"saved transcript takes precedence");
            m.caption=null;
            c.needEmoji=true;
            String prefix=kind==1?"\uD83C\uDFA4 ":"\uD83D\uDCCE ";
            check(c.show(m).equals(prefix+"saved transcript second line"),"existing media prefix");
            c.needEmoji=false;
            for(int format=1;format<=4;format++) {
                String actual=c.preview(format,"Alice",false).toString();
                check(actual.contains("saved transcript second line"),"format "+format);
                check(actual.contains("Alice")== (format==1 || format==3),"sender "+format);
            }
            c.preview(4,"Alice",true);check(c.thumbCalls>0,"thumbnail path");
            m.messageOwner.message="x".repeat(200);
            check(c.show(m).equals("x".repeat(150)),"preview limit");
            m.messageOwner.message="text to highlight";
            m.messageTrimmedToHighlight="highlighted";m.messageTrimmedToHighlightCut=true;m.highlightedWords.add("highlighted");
            c.hasNameInMessage=true;
            check(c.show(m).equals("highlighted"),"search highlight");
            c.hasNameInMessage=false;
        }
        for(int kind:new int[]{3,4,5,6}) {
            MessageObject m=new MessageObject();m.messageOwner.kind=kind;m.caption="regular caption\nsecond line";
            check(c.show(m).equals("regular caption second line"),"ordinary caption "+kind);
            check(m.spoiled>0,"login-code masking hook");
        }
        check(MediaDataController.animations>0 && MediaDataController.flags==3,"emoji/spoiler/strike hooks");
        MessageObject empty=new MessageObject();empty.caption="";
        check(c.show(empty).isEmpty(),"empty caption");
        MessageObject notSaved=saved(1,"not saved");notSaved.messageOwner.transcribed=false;
        check(c.show(notSaved).isEmpty(),"do not mistake local voice text for a saved transcript");
        check(c.show(null).isEmpty(),"no caption message");
        c.message=new MessageObject();
        MessageObject round=saved(2,"album transcript");
        c.groupMessages=new ArrayList<>(Arrays.asList(null,c.message,round));
        check(c.preview(4,"Alice",false).toString().equals("album transcript"),"selected album message");
        c.groupMessages.add(saved(1,"second caption"));
        check(c.preview(4,"Alice",false).length()==0,"multiple captions use existing media summary path");
        System.out.println("PASS saved voice/round transcripts, captions, groups, formatting, highlighting, thumbnails and style hooks");
    }
}
'''
