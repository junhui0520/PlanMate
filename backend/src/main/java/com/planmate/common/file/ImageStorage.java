package com.planmate.common.file;

import java.util.Optional;

import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

/**
 * 사진 저장소 (12/04 팀 결정: jpg·png·webp, 1장 5MB까지). 사진을 저장·읽기·지우는 일은 모두 여기만 거친다.
 * 지금 구현은 서버 폴더(LocalImageStorage). 외부 저장소로 바꿀 때는 이 틀의 구현만 새로 만들면 된다.
 * 기능 코드는 DB에 store()가 돌려준 사진 주소("/api/images/post/<이름>.jpg")만 저장한다.
 */
public interface ImageStorage {

    /** 5MB (12/04 팀 결정). 화면 shared/api/imageApi.ts의 IMAGE_MAX_BYTES와 같은 값 */
    long MAX_BYTES = 5L * 1024 * 1024;

    /**
     * 형식(파일 앞부분 내용으로 판정: jpg·png·webp)·크기(5MB)를 검사하고 겹치지 않는 새 이름으로 저장한다.
     * 형식이 다르면 IMAGE_INVALID_TYPE, 크면 IMAGE_TOO_LARGE, 빈 파일이면 INVALID_INPUT.
     * @return 사진 주소 ("/api/images/{종류}/{새 이름}")
     */
    String store(ImageCategory category, MultipartFile file);

    /** 이 종류의 우리 저장소 사진 주소이고 파일이 실제로 있으면 true (기능이 받은 주소를 저장하기 전에 확인) */
    boolean exists(ImageCategory category, String imageUrl);

    /** 사진 보기용. 이름이 형식에 맞지 않거나 파일이 없으면 empty */
    Optional<StoredImage> load(ImageCategory category, String fileName);

    /** 사진 지우기. 우리 저장소 주소가 아니거나(null 포함) 이미 없으면 아무것도 하지 않는다 */
    void delete(String imageUrl);

    /**
     * 트랜잭션이 성공(commit)한 뒤에 지운다. 저장이 실패해 되돌려지면 옛 사진이 그대로 남아야 하기 때문.
     * 트랜잭션 밖에서 부르면 바로 지운다.
     */
    default void deleteAfterCommit(String imageUrl) {
        if (imageUrl == null) return;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    delete(imageUrl);
                }
            });
        } else {
            delete(imageUrl);
        }
    }

    /** 읽은 사진 (내용·형식) */
    record StoredImage(Resource resource, MediaType mediaType) {
    }
}
