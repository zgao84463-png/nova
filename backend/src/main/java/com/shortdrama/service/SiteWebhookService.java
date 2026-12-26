package com.shortdrama.service;
public interface SiteWebhookService { void receive(byte[] payload,String signature); }
