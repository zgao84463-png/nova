package com.shortdrama.service.impl;

import com.shortdrama.config.R2Properties;
import com.shortdrama.service.R2StorageService;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PosterServiceTest {
    @TempDir Path temp;
    final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    final R2StorageService storage=mock(R2StorageService.class);
    final R2Properties config=new R2Properties();
    final String prefix="https://cdn.novadramasshort.com/";
    final String key="nova/imports/archive-2026/456/covers/cover-bd91.jpg";
    PosterServiceImpl service;
    @BeforeEach void setup() {
        config.setEnabled(true);
        config.setPublicDomain(prefix);
        service=new PosterServiceImpl(jdbc,storage,config,true);
    }
    @AfterEach void stop(){service.stop();}

    Path fixture(int width,boolean alpha) throws Exception {
        BufferedImage image=new BufferedImage(width,width*3/2,
            alpha?BufferedImage.TYPE_INT_ARGB:BufferedImage.TYPE_INT_RGB);
        Random r=new Random(72);
        for(int y=0;y<image.getHeight();y++)for(int x=0;x<width;x++)image.setRGB(x,y,r.nextInt());
        Path file=Files.createTempFile(temp,"synthetic-",alpha?".png":".jpg");
        assertTrue(ImageIO.write(image,alpha?"png":"jpg",file.toFile()));
        image.flush();
        return file;
    }

    @Test void onlyPreparedCatalogArtworkCanCreateStorageWork() {
        assertEquals(key,service.resolve(prefix+key).key);
        assertNotNull(service.resolve("/api/images/aa111111111111111111111111111111"));
        for(String bad:Arrays.asList("https://example.org/"+key,prefix+"nova/videos/file.jpg",
                prefix+"nova/log-archives/file.jpg",prefix+"sites/unconfigured.invalid/"+key,
                prefix+"nova/imports/../covers/p.jpg",prefix+key+"?a=1","http://cdn.novadramasshort.com/"+key,
                "//unlisted.invalid/api/images/11111111111111111111111111111111")) {
            assertNull(service.resolve(bad));
            assertTrue(service.variants(bad,true).isEmpty());
        }
        assertTrue(service.variants(prefix+key,false).isEmpty());
        config.setEnabled(false);
        assertTrue(service.variants(prefix+key,true).isEmpty());
        verifyNoInteractions(storage,jdbc);
    }
    @Test void onlySmallerSizesKeepAspectAndCleanTemporaryFiles() throws Exception {
        Path input=fixture(1000,false);
        List<Path> generated=new ArrayList<>();
        String widths=PosterEncoder.encode(input,(width,path)->{
            BufferedImage image=ImageIO.read(path.toFile());
            assertEquals(width,image.getWidth());
            assertEquals(width*3/2,image.getHeight());
            assertTrue(Files.size(path)<Files.size(input));
            generated.add(path);
        });
        assertEquals("128,384,576,864",widths);
        assertTrue(generated.stream().noneMatch(Files::exists));
        assertEquals("",PosterEncoder.encode(fixture(220,false),(n,p)->fail()));
        assertEquals("",PosterEncoder.encode(fixture(460,true),(n,p)->fail()));
        assertEquals("128,384",PosterEncoder.encode(fixture(512,false),(n,p)->assertTrue(n<=512)));
    }
    @Test void asynchronousPublicationIsDeduplicatedAndVerified() throws Exception {
        Path input=fixture(768,false);
        Map<String,Long> sizes=new ConcurrentHashMap<>();
        sizes.put(key,Files.size(input));
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        when(storage.head(anyString())).thenAnswer(inv->HeadObjectResponse.builder().contentLength(sizes.get(inv.getArgument(0,String.class))).build());
        doAnswer(inv->{
            entered.countDown();release.await(5,TimeUnit.SECONDS);
            Files.copy(input,inv.getArgument(1,Path.class));
            return null;
        }).when(storage).download(eq(key),any(Path.class));
        when(storage.publicUrl(anyString())).thenAnswer(inv->prefix+inv.getArgument(0,String.class));
        when(storage.put(anyString(),any(Path.class),eq("image/jpeg"))).thenAnswer(inv->{
            String path=inv.getArgument(0,String.class);
            assertTrue(path.matches("nova/posters/v1/[a-f0-9]{64}/[0-9]+\\.jpg"));
            sizes.put(path,Files.size(inv.getArgument(1,Path.class)));
            return prefix+path;
        });
        assertTrue(service.variants(prefix+key,true).isEmpty());
        assertTrue(entered.await(4,TimeUnit.SECONDS));
        for(int i=0;i<5;i++)assertTrue(service.variants(prefix+key,true).isEmpty());
        release.countDown();
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(service.variants(prefix+key,false).isEmpty() && System.nanoTime()<until) Thread.sleep(20);
        Map<String,String> output=service.variants(prefix+key,true);
        assertEquals(Arrays.asList("128","384","576"),new ArrayList<>(output.keySet()));
        for(String url:output.values())assertTrue(sizes.containsKey(url.substring(prefix.length())));
        verify(storage,times(1)).download(eq(key),any(Path.class));
        verify(storage,never()).delete(anyString());
    }
    @Test void failedVerificationLeavesOriginalAsOnlyChoice() throws Exception {
        CountDownLatch latch=new CountDownLatch(1);
        when(storage.head(key)).thenAnswer(inv->{latch.countDown();return HeadObjectResponse.builder().contentLength(12L*1024*1024).build();});
        assertTrue(service.variants(prefix+key,true).isEmpty());
        assertTrue(latch.await(4,TimeUnit.SECONDS));
        assertTrue(service.variants(prefix+key,false).isEmpty());
        verify(storage,never()).download(anyString(),any(Path.class));
    }
}
