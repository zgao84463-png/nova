package com.shortdrama.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Keep all media in one immutable job directory for both R2 and the authorized proxy. */
final class HlsLadder {
    private HlsLadder() {}
    private static final class Track {
        final List<Double> durations=new ArrayList<>();
        long bytes, peak;
        double seconds;
        Track(Path folder,String name) throws IOException {
            List<String> lines=Files.readAllLines(folder.resolve(name+".m3u8"),StandardCharsets.UTF_8);
            check(lines.contains("#EXT-X-ENDLIST") && lines.contains("#EXT-X-INDEPENDENT-SEGMENTS"));
            double duration=0;
            for(String line:lines){
                if(line.startsWith("#EXTINF:")){
                    try{duration=Double.parseDouble(line.substring(8).split(",",2)[0]);}
                    catch(NumberFormatException e){throw new IOException("Invalid HLS duration",e);}
                }else if(!line.isEmpty()&&!line.startsWith("#")){
                    check(line.matches(name+"-[0-9]{5,}\\.ts") && duration>0 && duration<=4);
                    long size=Files.size(folder.resolve(line));
                    check(size>0);
                    durations.add(duration);seconds+=duration;bytes+=size;
                    peak=Math.max(peak,(long)Math.ceil(size*8.0/duration));
                    duration=0;
                }
            }
            check(bytes>0 && duration==0);
        }
        String info(String name){
            return "#EXT-X-STREAM-INF:BANDWIDTH="+peak+",AVERAGE-BANDWIDTH="+(long)Math.ceil(bytes*8.0/seconds)+"\n"+name+".m3u8\n";
        }
    }
    private static void check(boolean ok) throws IOException {
        if(!ok)throw new IOException("Incomplete or mismatched HLS renditions");
    }
    static void write(Path folder) throws IOException {
        Track main=new Track(folder,"main"),mobile=new Track(folder,"mobile");
        check(main.durations.equals(mobile.durations));
        // If the small encode is not cheaper, publish only the normal media playlist.
        if(mobile.bytes>=main.bytes || mobile.peak>=main.peak){
            Files.move(folder.resolve("main.m3u8"),folder.resolve("index.m3u8"));
            try(DirectoryStream<Path> files=Files.newDirectoryStream(folder,"mobile*")){
                for(Path file:files)Files.delete(file);
            }
            return;
        }
        String master="#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-INDEPENDENT-SEGMENTS\n"+mobile.info("mobile")+main.info("main");
        Files.write(folder.resolve("index.m3u8"),master.getBytes(StandardCharsets.UTF_8));
    }
}
