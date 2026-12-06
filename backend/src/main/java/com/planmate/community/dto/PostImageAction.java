package com.planmate.community.dto;

/**
 * PUB-01-03 게시·PUB-02-05 수정 때 대표 사진을 어떻게 할지 (12/06 조장 결정).
 * - KEEP: 지금 사진 그대로 (처음 게시면 사진 없음). 파일을 같이 보내면 INVALID_INPUT
 * - REPLACE: 같이 보낸 사진 파일로 저장·교체. 파일이 없으면 INVALID_INPUT
 * - REMOVE: 사진 빼기. 파일을 같이 보내면 INVALID_INPUT
 * 비우면 파일이 있을 때 REPLACE, 없을 때 KEEP.
 */
public enum PostImageAction {
    KEEP,
    REPLACE,
    REMOVE
}
