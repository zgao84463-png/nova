package com.shortdrama;

import java.io.ObjectStreamClass;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.SimpleMetadataReaderFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.shortdrama.controller.BillingController;
import com.shortdrama.service.AccountIdentityService.EmailPrincipal;
import com.shortdrama.service.impl.*;
import static org.junit.jupiter.api.Assertions.*;

class ServiceStructureTest {
    @Test void businessContractsHaveExactlyOneNamedImplementation() throws Exception {
        Resource[] files=new PathMatchingResourcePatternResolver().getResources("classpath*:com/shortdrama/service/*Service.class");
        assertTrue(files.length>0,"Service contracts must be discovered");
        SimpleMetadataReaderFactory reader=new SimpleMetadataReaderFactory();
        for(Resource file:files){String name=reader.getMetadataReader(file).getClassMetadata().getClassName();Class<?> contract=Class.forName(name);assertTrue(contract.isInterface(),name);
            Class<?> impl=Class.forName(name.replace(".service.",".service.impl.")+"Impl");assertTrue(contract.isAssignableFrom(impl));assertNotNull(impl.getAnnotation(org.springframework.stereotype.Service.class));
        }
    }
    @Test void transactionAsyncAndIdentityContractsSurviveSeparation() throws Exception {
        assertNotNull(BillingServiceImpl.class.getMethod("pay",String.class,String.class).getAnnotation(Transactional.class));
        assertNotNull(VideoTranscodeServiceImpl.class.getMethod("transcode",Long.class).getAnnotation(Async.class));
        assertEquals("com.shortdrama.service.AccountIdentityService$EmailPrincipal",EmailPrincipal.class.getName());
        assertEquals(1L,ObjectStreamClass.lookup(EmailPrincipal.class).getSerialVersionUID());
    }
    @Test void checkoutEndpointSuspendsControllerTransaction() throws Exception {
        Transactional tx=BillingController.class.getMethod("checkout",String.class).getAnnotation(Transactional.class);
        assertNotNull(tx);
        assertEquals(Propagation.NOT_SUPPORTED,tx.propagation());
        assertEquals(Propagation.NOT_SUPPORTED,BillingController.class.getMethod("capture",String.class)
            .getAnnotation(Transactional.class).propagation());
    }
}
