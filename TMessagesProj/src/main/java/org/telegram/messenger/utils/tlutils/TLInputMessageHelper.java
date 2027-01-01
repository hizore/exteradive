package org.telegram.messenger.utils.tlutils;

import org.telegram.tlgen.TLGen_InputMessage;
import org.telegram.tlgen.TLGen_InputMessage_inputMessageID;
import java.util.ArrayList;
import java.util.Collection;

public final class TLInputMessageHelper {
    private TLInputMessageHelper() {}

    public static TLGen_InputMessage of(int id) {
        TLGen_InputMessage_inputMessageID result = new TLGen_InputMessage_inputMessageID();
        result.id = id;
        return result;
    }

    public static ArrayList<TLGen_InputMessage> of(Collection<Integer> ids) {
        ArrayList<TLGen_InputMessage> result = new ArrayList<>(ids.size());
        for (int id : ids) result.add(of(id));
        return result;
    }
}
