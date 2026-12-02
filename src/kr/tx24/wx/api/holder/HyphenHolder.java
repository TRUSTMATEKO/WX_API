package kr.tx24.wx.api.holder;

import kr.tx24.lib.map.SharedMap;
import kr.tx24.wx.api.hyphen.HyphenPisp;

/** 공통 기관코드와 전문 키로 HYPHEN 0600/400 예금주 조회 전문을 전송한다. */
final class HyphenHolder implements HolderProvider {

    private final SharedMap<String, Object> profileMap;

    HyphenHolder(boolean test, String org, String key) {

        profileMap = SharedMap.<String, Object>of()
                .add("env", test ? "test" : "prod")
                .add("hqId", "SYSTEM-HOLDER")
                .add("company", org)
                .add("acqKey2", key);
    }

    @Override
    public SharedMap<String, Object> holder(String bank, String account) {

        SharedMap<String, Object> inputMap = SharedMap.<String, Object>of()
                .add("recvBankCd", bank)
                .add("recvAccount", account);
        return new SharedMap<>(new HyphenPisp(profileMap).holder(inputMap));
    }
}
