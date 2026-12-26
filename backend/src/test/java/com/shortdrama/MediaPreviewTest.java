package com.shortdrama;
import com.shortdrama.controller.MediaController;
import com.shortdrama.dao.TranscodeJobDao;
import com.shortdrama.entity.TranscodeJobEntity;
import com.shortdrama.service.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.web.context.request.*;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
class MediaPreviewTest {
    TranscodeJobDao jobs;AccountIdentityService identity;R2StorageService storage;BillingService billing;AdminAccessService access;OperatorService operators;MediaController controller;MockHttpServletRequest req;
    @BeforeEach void setup(){jobs=mock(TranscodeJobDao.class);identity=mock(AccountIdentityService.class);storage=mock(R2StorageService.class);billing=mock(BillingService.class);access=mock(AdminAccessService.class);operators=mock(OperatorService.class);controller=new MediaController(jobs,identity,storage,billing,access,operators);req=new MockHttpServletRequest();req.getSession();when(operators.current(any())).thenReturn(null);RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));TranscodeJobEntity job=new TranscodeJobEntity();job.setId(1L);job.setDramaId(7);job.setEpisodeNumber(9);job.setStatus("COMPLETED");job.setOutputPath("r2:nova/series/test/episode9/index.m3u8");when(jobs.selectById(1L)).thenReturn(job);}
    @AfterEach void clear(){RequestContextHolder.resetRequestAttributes();}
    @Test void verifiedOperatorPreviewsProtectedEpisodeWithoutBilling(){when(operators.current(req.getSession())).thenReturn(Collections.singletonMap("id",1));controller.hls(1,null,null);verifyNoInteractions(billing,identity);verify(storage).serve("nova/series/test/episode9/index.m3u8",null,"/api/media/1/hls/index.m3u8?key=");}
    @Test void administratorPreviewsWithoutBilling(){when(access.isAdmin(req.getSession())).thenReturn(true);controller.hls(1,null,null);verifyNoInteractions(billing,identity);}
    @Test void ordinaryViewerStillRequiresOriginalPaidRights(){when(identity.subject()).thenReturn("viewer");controller.hls(1,null,null);verify(billing).requireWatch("viewer",7,9);}
    @Test void revokedOrForgedSessionCannotBypassBilling(){req.getSession().setAttribute("NOVA_OPERATOR_ID",1L);when(identity.subject()).thenReturn("viewer");doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.PAYMENT_REQUIRED,"locked")).when(billing).requireWatch("viewer",7,9);assertThrows(ResponseStatusException.class,()->controller.hls(1,null,null));verifyNoInteractions(storage);}
    @Test void operatorStillCannotReadOtherObjectDirectories(){when(operators.current(req.getSession())).thenReturn(Collections.singletonMap("id",1));assertThrows(ResponseStatusException.class,()->controller.hls(1,"nova/series/other/secret.ts",null));verifyNoInteractions(storage);assertThrows(ResponseStatusException.class,()->controller.hls(1,"nova/series/test/episode9/../secret.ts",null));}
}
