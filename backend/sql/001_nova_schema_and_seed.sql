-- NOVA short drama tables. Existing application tables are not modified.
SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS nova_drama (
 id INT PRIMARY KEY, title VARCHAR(120) NOT NULL, en VARCHAR(160) NOT NULL,
 genre VARCHAR(40) NOT NULL, description TEXT NOT NULL, image VARCHAR(2048) NOT NULL,
 rating DECIMAL(3,1) NOT NULL DEFAULT 0, status VARCHAR(30) NOT NULL, color VARCHAR(20) NOT NULL,
 tags JSON NOT NULL, views BIGINT NOT NULL DEFAULT 0,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 INDEX idx_nova_drama_genre(genre), INDEX idx_nova_drama_rating(rating)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS nova_episode (
 id INT PRIMARY KEY AUTO_INCREMENT, drama_id INT NOT NULL, number INT NOT NULL,
 title VARCHAR(160) NOT NULL, video_url VARCHAR(2048) NOT NULL, sample BOOLEAN NOT NULL DEFAULT TRUE,
 UNIQUE KEY uk_nova_episode(drama_id, number),
 CONSTRAINT fk_nova_episode_drama FOREIGN KEY (drama_id) REFERENCES nova_drama(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS nova_user (
 subject VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 display_name VARCHAR(255) NOT NULL, email VARCHAR(320), avatar VARCHAR(2048),
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS nova_favorite (
 subject VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, drama_id INT NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(subject, drama_id),
 CONSTRAINT fk_nova_favorite_user FOREIGN KEY (subject) REFERENCES nova_user(subject),
 CONSTRAINT fk_nova_favorite_drama FOREIGN KEY (drama_id) REFERENCES nova_drama(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS nova_progress (
 subject VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, drama_id INT NOT NULL,
 episode_number INT NOT NULL, seconds DOUBLE NOT NULL DEFAULT 0,
 updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 PRIMARY KEY(subject, drama_id),
 CONSTRAINT fk_nova_progress_user FOREIGN KEY (subject) REFERENCES nova_user(subject),
 CONSTRAINT fk_nova_progress_episode FOREIGN KEY (drama_id, episode_number) REFERENCES nova_episode(drama_id, number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Fictional catalog and public Blender demonstration videos.
INSERT INTO nova_drama(id,title,en,genre,description,image,rating,status,color,tags,views) VALUES ('1','月光失控时','When Moonlight Falls','都市','她以为那场意外带走了所有答案，却不知道他一直在月光尽头等她。','https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&w=900&q=85','9.8','新剧','#bd82ff','["高甜","破镜重圆"]','1280000') ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (1,1,'第 1 集','https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (1,2,'第 2 集','https://storage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (1,3,'第 3 集','https://storage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_drama(id,title,en,genre,description,image,rating,status,color,tags,views) VALUES ('2','错位心跳','The Double Take','悬疑','同一张脸，两个身份，一场不能输的心动博弈。','https://images.unsplash.com/photo-1506794778202-cad84cf45f1d?auto=format&fit=crop&w=900&q=85','9.6','精选','#f29f67','["反转","双向奔赴"]','1174900') ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (2,1,'第 1 集','https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (2,2,'第 2 集','https://storage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (2,3,'第 3 集','https://storage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_drama(id,title,en,genre,description,image,rating,status,color,tags,views) VALUES ('3','偏爱藏不住','A Love Unspoken','甜宠','当全世界都看出他的偏爱，只有她还在装作不懂。','https://images.unsplash.com/photo-1517841905240-472988babdf9?auto=format&fit=crop&w=900&q=85','9.7','新剧','#ff8fb4','["暗恋成真","高能甜"]','1069800') ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (3,1,'第 1 集','https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (3,2,'第 2 集','https://storage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (3,3,'第 3 集','https://storage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_drama(id,title,en,genre,description,image,rating,status,color,tags,views) VALUES ('4','长安有故人','Echoes of Chang An','古装','一纸婚书，两座城池，乱世里最难守住的是初心。','https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&w=900&q=85','9.5','精选','#e5b66e','["宿命","权谋"]','964700') ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (4,1,'第 1 集','https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (4,2,'第 2 集','https://storage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (4,3,'第 3 集','https://storage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_drama(id,title,en,genre,description,image,rating,status,color,tags,views) VALUES ('5','重启人生后','Restarted','逆袭','这一世，她要把失去的名字、爱和掌声全部赢回来。','https://images.unsplash.com/photo-1524504388940-b1c1722653e1?auto=format&fit=crop&w=900&q=85','9.4','新剧','#6ab6ff','["重生","爽剧"]','859600') ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (5,1,'第 1 集','https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (5,2,'第 2 集','https://storage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (5,3,'第 3 集','https://storage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_drama(id,title,en,genre,description,image,rating,status,color,tags,views) VALUES ('6','玫瑰有刺','Thorns of Rose','霸总','她是他最锋利的玫瑰，也是唯一能让他低头的人。','https://images.unsplash.com/photo-1488426862026-3ee34a7d66df?auto=format&fit=crop&w=900&q=85','9.3','精选','#ff5e84','["先婚后爱","极限拉扯"]','754500') ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (6,1,'第 1 集','https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (6,2,'第 2 集','https://storage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (6,3,'第 3 集','https://storage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_drama(id,title,en,genre,description,image,rating,status,color,tags,views) VALUES ('7','深海来信','Letters from the Deep','悬疑','每一封来自深海的信，都在指向一桩被掩埋的真相。','https://images.unsplash.com/photo-1494790108377-be9c29b29330?auto=format&fit=crop&w=900&q=85','9.2','新剧','#72c9d8','["救赎","追凶"]','649400') ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (7,1,'第 1 集','https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (7,2,'第 2 集','https://storage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (7,3,'第 3 集','https://storage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_drama(id,title,en,genre,description,image,rating,status,color,tags,views) VALUES ('8','只对你失控','Unsteady Around You','甜宠','清醒克制的成年人，只在她面前失去分寸。','https://images.unsplash.com/photo-1504593811423-6dd665756598?auto=format&fit=crop&w=900&q=85','9.1','精选','#a891ff','["年下","双洁"]','544300') ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (8,1,'第 1 集','https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (8,2,'第 2 集','https://storage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (8,3,'第 3 集','https://storage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',TRUE) ON DUPLICATE KEY UPDATE id = id;
