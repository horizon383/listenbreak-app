package com.dsh.listenbreak;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/** 手动记录手机听不到的暴露（演唱会、夜店、KTV…），计入当天剂量。 */
public final class ExposureLog {

    public static final class Scene {
        public final String name;
        public final int db;
        public final String note;

        Scene(String name, int db, String note) {
            this.name = name;
            this.db = db;
            this.note = note;
        }
    }

    public static final Scene[] SCENES = new Scene[]{
            new Scene("演唱会 / 音乐节", 100, "站后排、带耳塞；前排音箱下面是危险区"),
            new Scene("夜店 / 酒吧", 105, "别贴着音箱，中场去安静处"),
            new Scene("KTV / 包厢", 95, "少飙高音，别对着音箱唱"),
            new Scene("电影院", 90, "一般安全，动作片爆炸声偏响"),
            new Scene("健身房团课", 90, "教练音响通常开得很大"),
            new Scene("摩托车 / 骑行风噪", 95, "风噪是最被低估的伤耳源，建议耳塞"),
            new Scene("打靶 / 爆竹", 130, "峰值级噪声，必须护听器，一次就可能永久损伤")
    };

    private ExposureLog() {}

    public static void add(Context c, Scene scene, int minutes) {
        if (scene == null || minutes <= 0) return;
        try {
            Engine e = Engine.peek();
            if (e != null && e.isStarted()) {
                e.addManualExposure(scene.db, minutes, scene.name);
                return;
            }
            final String day = Prefs.todayKey();
            final long at = System.currentTimeMillis();
            Prefs.updateHistory(c, new Prefs.HistoryEdit() {
                @Override
                public void apply(JSONObject hist) throws Exception {
                    JSONObject o = hist.optJSONObject(day);
                    if (o == null) o = new JSONObject();
                    double dose = o.optDouble("dose", 0.0)
                            + DoseModel.dosePa2h(scene.db, minutes * 60000L);
                    o.put("dose", Math.round(dose * 1e9) / 1e9);
                    JSONArray arr = o.optJSONArray("exp");
                    if (arr == null) arr = new JSONArray();
                    JSONObject ev = new JSONObject();
                    ev.put("at", at);
                    ev.put("db", scene.db);
                    ev.put("min", minutes);
                    ev.put("src", scene.name);
                    arr.put(ev);
                    o.put("exp", arr);
                    hist.put(day, o);
                }
            });
            Diagnostics.add("手动暴露：" + scene.name + " " + minutes + " 分钟");
        } catch (Throwable t) {
            Diagnostics.add("手动暴露写入失败：" + t);
        }
    }
}
