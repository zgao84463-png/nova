package com.shortdrama.service.impl;
import com.shortdrama.utils.AdminCatalogValidation;

import com.shortdrama.service.*;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** 管理可复用海报素材，验证真实图片并重新编码后存入 R2，不保留原文件的活动内容。 */
@Service("imageAssetService")
public class ImageAssetServiceImpl implements ImageAssetService {
    private final JdbcTemplate jdbc;
    private final R2StorageService storage;
    public ImageAssetServiceImpl(JdbcTemplate jdbc, R2StorageService storage) { this.jdbc = jdbc; this.storage = storage; }

    /** 按名称分页检索图片索引，返回永久站内图片地址，不暴露存储凭证。 */
    @Override
    public Map<String, Object> list(String query, int page) {
        String q = AdminCatalogValidation.text(query, 255, "图片名称", false);
        int current = Math.max(1, Math.min(page, 100000));
        String where = " WHERE LOCATE(?,name)>0";
        List<Map<String, Object>> items = jdbc.queryForList("SELECT * FROM nova_image_asset" + where + " ORDER BY created_at DESC,id DESC LIMIT 24 OFFSET ?", q, (current - 1) * 24);
        items.forEach(this::decorate);
        Map<String, Object> result = new LinkedHashMap<>(); result.put("items", items); result.put("page", current);
        result.put("total", jdbc.queryForObject("SELECT COUNT(*) FROM nova_image_asset" + where, Integer.class, q));
        return result;
    }

    /** 限制体积与解码像素，先读取图片头部，再转换为静态 PNG/JPEG；临时文件始终清理。 */
    @Override
    public Map<String, Object> upload(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > 10 * 1024 * 1024) bad("图片不能为空，单张最大 10MB");
        String name = Objects.toString(file.getOriginalFilename(), "图片").replaceAll("[\\\\/\\p{Cntrl}]", "_");
        name = AdminCatalogValidation.text(name, 255, "图片名称", true);
        Path temp = null;
        String id = UUID.randomUUID().toString().replace("-", "");
        String key = null;
        boolean uploaded = false;
        try (InputStream input = file.getInputStream(); ImageInputStream imageInput = ImageIO.createImageInputStream(input)) {
            if (imageInput == null) bad("无法读取图片");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) bad("请上传 PNG、JPG、GIF 或 BMP 图片");
            ImageReader reader = readers.next();
            BufferedImage image;
            String format;
            int width, height;
            try {
                format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!Arrays.asList("png", "jpeg", "jpg", "gif", "bmp").contains(format)) bad("不支持此图片格式");
                reader.setInput(imageInput, true, true);
                width = reader.getWidth(0); height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 8000 || height > 8000 || (long)width * height > 32000000) bad("图片边长最大 8000 像素，总像素最大 3200 万");
                image = reader.read(0);
                if (image == null) bad("图片内容无效");
            } finally { reader.dispose(); }
            boolean jpeg = "jpeg".equals(format) || "jpg".equals(format);
            String extension = jpeg ? "jpg" : "png", mime = jpeg ? "image/jpeg" : "image/png";
            key = "nova/images/" + id + "." + extension;
            temp = Files.createTempFile("nova-image-", "." + extension);
            if (!ImageIO.write(image, extension, temp.toFile())) throw new IOException("无法编码图片");
            image.flush();
            long size = Files.size(temp);
            if (size > 10 * 1024 * 1024) bad("转换后的图片超过 10MB，请缩小尺寸后上传");
            storage.put(key, temp, mime); uploaded = true;
            jdbc.update("INSERT INTO nova_image_asset(id,name,object_key,mime,size,width,height) VALUES (?,?,?,?,?,?,?)", id, name, key, mime, size, width, height);
            return find(id);
        } catch (Exception e) {
            // 索引写入失败时清理本次唯一对象，避免未被素材库记录的云端文件。
            if (uploaded) try { storage.delete(key); } catch (Exception cleanup) { e.addSuppressed(cleanup); }
            if (e instanceof ResponseStatusException) throw (ResponseStatusException)e;
            if (e instanceof IOException) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片损坏或无法解码，请更换图片");
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "保存图片素材失败");
        } finally { if (temp != null) try { Files.deleteIfExists(temp); } catch (IOException ignored) { } }
    }

    /** 根据索引获取安全图片对象；游客读取海报不依赖 Google 或管理员登录。 */
    @Override
    public ResponseEntity<?> read(String id) {
        Map<String, Object> asset = find(id);
        return storage.serveImage((String)asset.get("object_key"), (String)asset.get("mime"));
    }

    /** 删除未使用素材；已被片库或文件夹引用的海报受到保护。 */
    @Override
    @Transactional
    public void delete(String id) {
        Map<String, Object> asset = find(id);
        String url = "/api/images/" + id, cdn = storage.publicUrl((String)asset.get("object_key"));
        jdbc.queryForList("SELECT id FROM nova_drama ORDER BY id FOR UPDATE");
        jdbc.queryForList("SELECT id FROM nova_media_series ORDER BY id FOR UPDATE");
        int refs = jdbc.queryForObject("SELECT COUNT(*) FROM nova_drama WHERE image=? OR image=?", Integer.class, url, cdn)
            + jdbc.queryForObject("SELECT COUNT(*) FROM nova_media_series WHERE image=? OR image=?", Integer.class, url, cdn);
        if (refs > 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "图片正在被短剧或文件夹使用，请先替换海报");
        storage.delete((String)asset.get("object_key"));
        jdbc.update("DELETE FROM nova_image_asset WHERE id=?", id);
    }

    /** 素材 ID 只接受本站 UUID，无图片索引时不访问对象存储。 */
    private Map<String, Object> find(String id) {
        if (id == null || !id.matches("[a-f0-9]{32}")) bad("图片标识无效");
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM nova_image_asset WHERE id=?", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "图片素材不存在");
        Map<String, Object> row = rows.get(0); decorate(row); return row;
    }
    private void decorate(Map<String, Object> row) { row.put("url", "/api/images/" + row.get("id")); }
    private static void bad(String message) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
