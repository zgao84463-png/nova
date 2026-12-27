package com.shortdrama.service;

import com.shortdrama.entity.*;
import java.util.*;

public interface SharedCatalogService {
    int canonical(int localId);
    int local(int canonicalId);
    DramaEntity create(DramaEntity value);
    void update(int localId,DramaEntity value);
    void episode(int localId,int number,EpisodeEntity value);
    void saveEpisode(int localId,int number,EpisodeEntity value);
    void deleteEpisode(int localId,int number,int episodeId);
    void published(int localId,boolean published);
    boolean published(int localId);
    Map<Integer,Boolean> publication();
    Map<Integer,long[]> counts(List<Integer> localIds);
    String actor(String subject,boolean write);
    void deleteActor(String subject);
}
