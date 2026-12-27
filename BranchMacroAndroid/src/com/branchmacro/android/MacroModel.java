package com.branchmacro.android;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class MacroModel {
    public static final String EMPTY_ID = "00000000-0000-0000-0000-000000000000";
    public static final String END_ID = "ffffffff-ffff-ffff-ffff-ffffffffffff";
    public static final String[] KIND_NAMES = {"タップ", "連打", "長押し", "スワイプ", "画像条件"};

    public enum Kind {
        Tap, Repeat, Hold, Swipe, Image;

        public static Kind fromString(String value) {
            if (value == null) return Tap;
            for (Kind k : values()) {
                if (k.name().equalsIgnoreCase(value)) return k;
            }
            return Tap;
        }
    }

    public static final class Step {
        public String id = UUID.randomUUID().toString();
        public String name = "";
        public Kind kind = Kind.Tap;
        public int x;
        public int y;
        public int endX;
        public int endY;
        public int delay;
        public int duration = 500;
        public int count = 3;
        public int interval = 80;
        public int similarity = 95;
        public boolean tapCenter;
        public byte[] template;
        public String yes = EMPTY_ID;
        public String no = EMPTY_ID;

        public Step copy() {
            Step s = new Step();
            s.id = id;
            s.name = name == null ? "" : name;
            s.kind = kind;
            s.x = x;
            s.y = y;
            s.endX = endX;
            s.endY = endY;
            s.delay = delay;
            s.duration = duration;
            s.count = count;
            s.interval = interval;
            s.similarity = similarity;
            s.tapCenter = tapCenter;
            s.template = template == null ? null : template.clone();
            s.yes = yes;
            s.no = no;
            return s;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            obj.put("id", id);
            obj.put("name", name == null ? "" : name);
            obj.put("kind", kind.name());
            obj.put("x", x);
            obj.put("y", y);
            obj.put("endX", endX);
            obj.put("endY", endY);
            obj.put("delay", delay);
            obj.put("duration", duration);
            obj.put("count", count);
            obj.put("interval", interval);
            obj.put("similarity", similarity);
            obj.put("tapCenter", tapCenter);
            if (template != null && template.length > 0) {
                obj.put("template", Base64.encodeToString(template, Base64.NO_WRAP));
            } else {
                obj.put("template", JSONObject.NULL);
            }
            obj.put("yes", yes == null ? EMPTY_ID : yes);
            obj.put("no", no == null ? EMPTY_ID : no);
            return obj;
        }

        public static Step fromJson(JSONObject obj) {
            Step s = new Step();
            s.id = obj.optString("id", UUID.randomUUID().toString());
            s.name = obj.optString("name", "");
            s.kind = Kind.fromString(obj.optString("kind", "Tap"));
            s.x = obj.optInt("x", 0);
            s.y = obj.optInt("y", 0);
            s.endX = obj.optInt("endX", 0);
            s.endY = obj.optInt("endY", 0);
            s.delay = obj.optInt("delay", 0);
            s.duration = obj.optInt("duration", 500);
            s.count = obj.optInt("count", 3);
            s.interval = obj.optInt("interval", 80);
            s.similarity = obj.optInt("similarity", 95);
            s.tapCenter = obj.optBoolean("tapCenter", false);
            if (!obj.isNull("template")) {
                String b64 = obj.optString("template", "");
                if (!b64.isEmpty()) s.template = Base64.decode(b64, Base64.DEFAULT);
            }
            s.yes = obj.optString("yes", EMPTY_ID);
            s.no = obj.optString("no", EMPTY_ID);
            return s;
        }
    }

    public static final class Macro {
        public int version = 1;
        public int width;
        public int height;
        public int loops = 1;
        public final List<Step> steps = new ArrayList<>();

        public Macro copy() {
            Macro m = new Macro();
            m.version = version;
            m.width = width;
            m.height = height;
            m.loops = loops;
            for (Step s : steps) m.steps.add(s.copy());
            return m;
        }

        public void validate() {
            if (version != 1 || width < 1 || width > 16384 || height < 1 || height > 16384
                    || loops < 0 || loops > 1000000 || steps.isEmpty() || steps.size() > 10000) {
                throw new IllegalArgumentException("マクロの形式・画面サイズ・操作数を確認してください。");
            }
            Set<String> ids = new HashSet<>();
            for (Step s : steps) {
                if (s == null || s.id == null || s.id.trim().isEmpty()
                        || s.id.equals(EMPTY_ID) || s.id.equals(END_ID) || !ids.add(s.id)) {
                    throw new IllegalArgumentException("操作IDが無効です。");
                }
            }
            for (int i = 0; i < steps.size(); i++) {
                Step s = steps.get(i);
                boolean inStart = s.x >= 0 && s.x < width && s.y >= 0 && s.y < height;
                boolean inEnd = s.endX >= 0 && s.endX < width && s.endY >= 0 && s.endY < height;
                if (s.delay < 0 || s.delay > 3600000 || s.duration < 50 || s.duration > 10000
                        || s.count < 1 || s.count > 10000 || s.interval < 0 || s.interval > 3600000
                        || (s.kind != Kind.Image && !(s.kind == Kind.Tap && s.tapCenter) && !inStart)
                        || (s.kind == Kind.Swipe && !inEnd)) {
                    throw new IllegalArgumentException((i + 1) + " 行目の座標・設定を確認してください。");
                }
                if (s.kind == Kind.Image) {
                    if (s.similarity < 70 || s.similarity > 100
                            || s.template == null || s.template.length == 0 || s.template.length > 2000000
                            || !validTarget(s.yes, i) || !validTarget(s.no, i)) {
                        throw new IllegalArgumentException((i + 1) + " 行目の画像条件・分岐先を確認してください。");
                    }
                    validateTemplate(s.template, width, height);
                }
            }
        }

        private boolean validTarget(String id, int index) {
            if (id == null || id.equals(EMPTY_ID) || id.equals(END_ID)) return true;
            for (int j = 0; j < steps.size(); j++) {
                if (steps.get(j).id.equals(id)) return true;
            }
            return false;
        }

        public String toJsonString() throws JSONException {
            JSONObject root = new JSONObject();
            root.put("version", version);
            root.put("width", width);
            root.put("height", height);
            root.put("loops", loops);
            JSONArray arr = new JSONArray();
            for (Step s : steps) arr.put(s.toJson());
            root.put("steps", arr);
            return root.toString(2);
        }

        public static Macro fromJsonString(String text) throws JSONException {
            JSONObject root = new JSONObject(text);
            Macro m = new Macro();
            m.version = root.optInt("version", 1);
            m.width = root.optInt("width", 0);
            m.height = root.optInt("height", 0);
            m.loops = root.optInt("loops", 1);
            JSONArray arr = root.optJSONArray("steps");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    m.steps.add(Step.fromJson(arr.getJSONObject(i)));
                }
            }
            m.validate();
            return m;
        }
    }

    public static void validateTemplate(byte[] png, int maxWidth, int maxHeight) {
        Bitmap bmp = BitmapFactory.decodeByteArray(png, 0, png.length);
        if (bmp == null) throw new IllegalArgumentException("条件画像は有効なPNG形式で指定してください。");
        try {
            int w = bmp.getWidth();
            int h = bmp.getHeight();
            if (w < 4 || h < 4 || w > Math.min(maxWidth, 2048) || h > Math.min(maxHeight, 2048)) {
                throw new IllegalArgumentException("条件画像は各辺4〜2048pxで、画面内に収まるサイズにしてください。");
            }
        } finally {
            bmp.recycle();
        }
    }
}
