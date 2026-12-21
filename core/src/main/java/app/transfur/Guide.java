package app.transfur;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** The same offline text is bundled into the core JAR and the APK. */
public final class Guide {
    public final String title, body;
    private final String index;
    private Guide(String title,String body) {
        this.title=title;
        this.body=body;
        this.index=normalize(title+" "+body);
    }
    public String toString() { return title; }
    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[-‐‑]","");
    }
    private static final List<Guide> topics=load();
    private static List<Guide> load() {
        List<Guide> result=new ArrayList<>();
        InputStream source=Guide.class.getResourceAsStream("/app/transfur/help.txt");
        if(source!=null) try(var reader=new BufferedReader(new InputStreamReader(source,StandardCharsets.UTF_8))) {
            String title=null;
            StringBuilder text=new StringBuilder();
            for(String line;(line=reader.readLine())!=null;) {
                if(line.startsWith("# ")) {
                    if(title!=null) result.add(new Guide(title,text.toString().trim()));
                    title=line.substring(2);
                    text.setLength(0);
                } else text.append(line).append('\n');
            }
            if(title!=null) result.add(new Guide(title,text.toString().trim()));
        } catch(IOException ignored) { result.clear(); }
        if(result.isEmpty()) result.add(new Guide("Help unavailable","Check the installation and reopen TransFur."));
        return result;
    }
    public static List<Guide> search(String query) {
        String[] words=normalize(query.trim()).split("\\s+");
        List<Guide> hits=new ArrayList<>();
        outer: for(Guide topic:topics) {
            for(String word:words) if(!topic.index.contains(word)) continue outer;
            hits.add(topic);
        }
        return hits;
    }
}
