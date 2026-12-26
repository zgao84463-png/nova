package com.shortdrama.service.impl;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

/** Preserve the source aspect ratio and avoid upscaling or replacing transparent artwork. */
final class PosterEncoder {
    static final int[] WIDTHS={128,384,576,864};
    interface Output { void put(int width,Path path) throws IOException; }
    private PosterEncoder() {}

    static String encode(Path src,Output output) throws IOException {
        BufferedImage decoded;
        int originalWidth;
        try (ImageInputStream in=ImageIO.createImageInputStream(src.toFile())) {
            if (in==null)throw new IOException("Unreadable image");
            Iterator<ImageReader> readers=ImageIO.getImageReaders(in);
            if (!readers.hasNext())throw new IOException("Invalid image");
            ImageReader reader=readers.next();
            try {
                reader.setInput(in,true,true);
                if (!Arrays.asList("jpeg","jpg","png").contains(reader.getFormatName().toLowerCase(Locale.ROOT)))return "";
                originalWidth=reader.getWidth(0);
                int h=reader.getHeight(0);
                if(originalWidth<384 || h<1 || originalWidth>8000 || h>8000 ||
                        (long)originalWidth*h>32_000_000 || h>4*originalWidth) return "";
                ImageReadParam params=reader.getDefaultReadParam();
                int sample=Math.max(1,originalWidth/864);
                params.setSourceSubsampling(sample,sample,0,0);
                decoded=reader.read(0,params);
            } finally { reader.dispose(); }
        }
        List<String> completed=new ArrayList<>();
        try {
            if(decoded.getColorModel().hasAlpha())return "";
            for(int width:WIDTHS) {
                if(width>decoded.getWidth() || width>=originalWidth)continue;
                int height=Math.max(1,(int)Math.round(decoded.getHeight()*(double)width/decoded.getWidth()));
                BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
                Graphics2D g=image.createGraphics();
                try {
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    g.setRenderingHint(RenderingHints.KEY_RENDERING,RenderingHints.VALUE_RENDER_QUALITY);
                    g.drawImage(decoded,0,0,width,height,null);
                } finally {g.dispose();}
                Path target=Files.createTempFile(src.getParent(),"size-",".jpg");
                try {
                    ImageWriter writer=ImageIO.getImageWritersByFormatName("jpeg").next();
                    try (ImageOutputStream out=ImageIO.createImageOutputStream(target.toFile())) {
                        writer.setOutput(out);
                        ImageWriteParam param=writer.getDefaultWriteParam();
                        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                        param.setCompressionQuality(width<384 ? .78f : .84f);
                        writer.write(null,new IIOImage(image,null,null),param);
                    } finally {writer.dispose();image.flush();}
                    if(Files.size(target)>=Files.size(src))continue;
                    output.put(width,target);
                    completed.add(Integer.toString(width));
                } finally {Files.deleteIfExists(target);}
            }
        } finally {decoded.flush();}
        return String.join(",",completed);
    }
}
