package ru.maxlauncher;

import android.util.Xml;
import org.json.*;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.util.*;

final class DialConfig {
    private final Map<String,String> fields = new HashMap<>();
    private final Map<String,Integer> numbers = new HashMap<>();
    private final Map<String,Integer> xs = new HashMap<>(), ys = new HashMap<>();
    private final File folder;
    private final boolean english = !"zh".equals(Locale.getDefault().getLanguage());

    private static JSONObject settings(File root, String name) {
        File f = new File(root.getParentFile(),name);
        if (f.isFile() && f.length() <= 262144) {
            try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
                byte[] bytes = new byte[(int)f.length()];
                in.readFully(bytes);
                return new JSONObject(new String(bytes,java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException | JSONException ignored) {}
        }
        return new JSONObject();
    }

    static int defaultId(File root) {
        return settings(root,"launcher.cfg").optInt("default_clock_id",2505);
    }

    static List<Integer> order(File root, int[] supported) {
        List<Integer> ids = new ArrayList<>();
        Set<Integer> remaining = new LinkedHashSet<>();
        for (int id : supported) if (new File(root,id+"/DialConf.xml").canRead()) remaining.add(id);
        JSONArray sizes = settings(root,"watchConfig.json").optJSONArray("resolutions");
        for (int i=0; sizes!=null && i<sizes.length(); i++) {
            JSONObject size = sizes.optJSONObject(i);
            if (size==null || size.optInt("width")!=320 || size.optInt("height")!=385) continue;
            JSONArray list = size.optJSONArray("watchfaceList");
            for (int j=0; list!=null && j<list.length(); j++) {
                JSONObject entry = list.optJSONObject(j);
                if (entry!=null && remaining.remove(entry.optInt("id"))) ids.add(entry.optInt("id"));
            }
            break;
        }
        ids.addAll(remaining);
        return ids;
    }

    DialConfig(File root, int id) throws Exception {
        folder = new File(root,Integer.toString(id));
        try (InputStream in = new BufferedInputStream(new FileInputStream(new File(folder,"DialConf.xml")))) {
            XmlPullParser parser = Xml.newPullParser();
            parser.setInput(in,"UTF-8");
            while (parser.next()!=XmlPullParser.END_DOCUMENT) {
                if (parser.getEventType()!=XmlPullParser.START_TAG || parser.getDepth()!=3) continue;
                String name = parser.getName(), value = parser.nextText().trim();
                fields.put(name,value);
                try { numbers.put(name,Integer.parseInt(value)); }
                catch (NumberFormatException ignored) {}
            }
        }
        if (get("id")!=id) throw new IOException("DialConf.xml");
        int width = get("coordinate_screen_width"), height = get("coordinate_screen_height");
        if (width<=0) width=320;
        // В описании 2206 указана только ширина исходного макета.
        if (height<=0) height=width==240 ? 282 : 385;
        for (Map.Entry<String,Integer> entry : numbers.entrySet()) {
            String name = entry.getKey();
            if (name.endsWith("_x")) xs.put(name.substring(0,name.length()-2),(int)(entry.getValue()*320f/width));
            if (name.endsWith("_y")) ys.put(name.substring(0,name.length()-2),(int)(entry.getValue()*385f/height));
        }
    }

    int get(String name) { return numbers.getOrDefault(name,0); }
    boolean on(String name) { return get(name)==1; }
    int x(String name) { return xs.getOrDefault(name,0); }
    int y(String name) { return ys.getOrDefault(name,0); }

    File file(String path) {
        File local = new File(folder,"en/"+path);
        return english && local.exists() ? local : new File(folder,path);
    }

    File resource(String name) {
        String path = fields.get(name.equals("compass_direction_degree_unit") ? name : name+"_src");
        if (path==null || !path.matches("res/[a-zA-Z0-9_/]+[.](png|jpg)")) return null;
        File f = file(path);
        return f.isFile() ? f : null;
    }
}
