package org.linkigram.lite.transport;

import org.drinkless.tdlib.JsonClient;
import org.json.JSONException;
import org.json.JSONObject;
import org.linkigram.lite.BuildConfig;
import org.linkigram.lite.crypto.CtrStream;

/** JSONJava is exclusively owned by ClientLoop. Check the loaded DSO before creating a client. */
public final class AndroidClient implements ClientLoop.NativeClient {
    private boolean verified;

    private static JSONObject execute(String request) throws JSONException {
        String result = JsonClient.execute(request);
        if (result == null) throw new IllegalStateException();
        return new JSONObject(result);
    }

    private static boolean option(String key, String expected) throws JSONException {
        JSONObject result = execute("{\"@type\":\"getOption\",\"name\":\"" + key + "\"}");
        return "optionValueString".equals(result.opt("@type")) && expected.equals(result.opt("value"));
    }

    @Override public boolean selectPort(int expected, int next) {
        if (!verified) {
            if (expected != 0 || next != 0 || !CtrStream.supported()) return false;
            try {
                JSONObject quiet = execute("{\"@type\":\"setLogVerbosityLevel\",\"new_verbosity_level\":0}");
                if (!"ok".equals(quiet.opt("@type")) || !NativeRoute.isBlocked()
                        || !option("version", BuildConfig.TD_VERSION)
                        || !option("commit_hash", BuildConfig.TD_REVISION)) return false;
                verified = true;
            } catch (JSONException badResponse) { return false; }
        }
        return NativeRoute.changePort(expected, next);
    }

    @Override public int create() {
        if (!verified || !NativeRoute.isBlocked()) throw new IllegalStateException();
        return JsonClient.createClientId();
    }

    @Override public void submit(int id, String request) { JsonClient.send(id, request); }
    @Override public String receive(double timeout) { return JsonClient.receive(timeout); }
}
