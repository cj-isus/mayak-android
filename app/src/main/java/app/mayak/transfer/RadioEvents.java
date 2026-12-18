package app.mayak.transfer;

import android.util.Base64;
import org.json.JSONException;
import org.json.JSONObject;

final class RadioEvents {
    interface Listener {
        void emit(JSONObject value);
    }
    static String encode(byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_PADDING | Base64.NO_WRAP | Base64.URL_SAFE);
    }
    static byte[] decode(String raw) {
        return Base64.decode(raw,Base64.NO_PADDING | Base64.NO_WRAP | Base64.URL_SAFE);
    }
    static JSONObject event(String type, Object... fields) {
        try {
            JSONObject obj=new JSONObject().put("type",type);
            for (int i=0; i<fields.length; i+=2) obj.put((String) fields[i],fields[i+1]);
            return obj;
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }
    private RadioEvents() {}
}
