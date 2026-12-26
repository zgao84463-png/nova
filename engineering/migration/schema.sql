-- Lab fixtures only. No table or grant changes and no customer data in the output.
START TRANSACTION READ ONLY;
SELECT IF(@@port=3307 AND @@datadir IN ('/opt/shortdrama-mysql/source/', '/opt/shortdrama-mysql/target/'),
          'PASS database','FAIL database');

SELECT IF(COUNT(*)=4,'PASS shared-admin','FAIL shared-admin')
FROM information_schema.views
WHERE table_schema='lab_glows'
  AND table_name IN ('nova_ad_operator','nova_operator_permission','nova_stripe_account_profile','nova_stripe_account_audit')
  AND is_updatable='YES'
  AND LOCATE(CONCAT('`lab_nova`.`',table_name,'`'),view_definition)>0;

SELECT IF(COUNT(*)=6,'PASS catalog-views','FAIL catalog-views')
FROM information_schema.views
WHERE table_schema IN ('lab_nova','lab_glows')
  AND table_name IN ('nova_drama','nova_episode','nova_taxonomy')
  AND is_updatable='YES'
  AND LOCATE(CONCAT('`lab_nova`.`nova_shared_',SUBSTRING(table_name,6),'`'),view_definition)>0;

SELECT IF(COUNT(*)=8,'PASS catalog-aliases','FAIL catalog-aliases')
FROM information_schema.views
WHERE table_schema='lab_glows'
  AND table_name IN ('nova_shared_drama','nova_shared_episode','nova_shared_actor',
                     'nova_shared_comment','nova_shared_comment_like','nova_shared_comment_review',
                     'nova_shared_sequence','nova_shared_taxonomy')
  AND LOCATE(CONCAT('`lab_nova`.`',table_name,'`'),view_definition)>0;

SELECT IF(COUNT(*)>0
          AND COUNT(*)=(SELECT COUNT(*) FROM lab_nova.nova_catalog_local)
          AND COUNT(*)=(SELECT COUNT(*) FROM lab_glows.nova_catalog_local)
          AND COUNT(*)=COUNT(a.shared_id) AND COUNT(*)=COUNT(b.shared_id),
          'PASS catalog-mappings','FAIL catalog-mappings')
FROM lab_nova.nova_shared_drama d
LEFT JOIN lab_nova.nova_catalog_local a ON a.shared_id=d.id
LEFT JOIN lab_glows.nova_catalog_local b ON b.shared_id=d.id;

SELECT IF((SELECT coins FROM lab_nova.nova_wallet WHERE subject='same-lab-subject')=11
      AND (SELECT coins FROM lab_glows.nova_wallet WHERE subject='same-lab-subject')=22,
      'PASS distinct-wallets','FAIL distinct-wallets');

SELECT IF(COUNT(*)=6 AND SUM(privilege_type='SELECT' AND is_grantable='NO'
            AND table_schema IN ('lab_nova','lab_glows')
            AND grantee=CONCAT(QUOTE(CONCAT('lab_ro_',SUBSTRING(table_schema,5))),'@',QUOTE('127.0.0.1'))
            AND table_name IN ('studio_obs_window_v1','studio_obs_traffic_v1','studio_obs_bots_v1'))=6
      AND NOT EXISTS (SELECT 1 FROM information_schema.schema_privileges
                      WHERE grantee IN ('''lab_ro_nova''@''127.0.0.1''','''lab_ro_glows''@''127.0.0.1'''))
      AND NOT EXISTS (SELECT 1 FROM information_schema.user_privileges
                      WHERE grantee IN ('''lab_ro_nova''@''127.0.0.1''','''lab_ro_glows''@''127.0.0.1''')
                        AND privilege_type<>'USAGE'),
      'PASS scoped-monitoring','FAIL scoped-monitoring')
FROM information_schema.table_privileges
WHERE grantee IN ('''lab_ro_nova''@''127.0.0.1''','''lab_ro_glows''@''127.0.0.1''');
ROLLBACK;
