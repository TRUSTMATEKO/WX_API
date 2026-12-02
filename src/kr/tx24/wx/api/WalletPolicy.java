package kr.tx24.wx.api;

import java.nio.charset.Charset;
import java.util.Set;

/**
 * Wallet API의 업무 계약 상수를 한곳에 둔다.
 *
 * <p>OPL_API의 {@code EwalletPolicy}와 같은 자리다. 코드·상한·기관 응답 코드처럼
 * 여러 계층이 같이 보는 값만 둔다. 설정에서 읽는 값은 {@link WalletConfig}에 있다.</p>
 */
public final class WalletPolicy {

    private static final Charset HYPHEN_CHARSET = Charset.forName("KSC5601");

    /** Wallet 업무와 기관 연동의 기준 시간대. */

    /** 원장에서 읽은 참조 설정의 고정 Redis 만료 시간. */
    public static final long REFERENCE_CACHE_SECONDS = 600L;

    /** 예금주 조회는 HTTP 통신 전체와 하이픈 TCP 응답 수신에 이 제한시간을 적용한다. */
    public static final int HOLDER_TIMEOUT_MILLIS = 15_000;

    /** 하이픈 송금 응답의 헤더와 본문을 수신하는 데 허용하는 시간이다. */
    public static final int TRANSFER_TIMEOUT_MILLIS = 30_000;

    /** 기관 전문이 응답 없이 끝난 경우의 코드. HyphenPisp가 요청 전문에 심어 돌려준다. */
    public static final String NO_RESPONSE = "X000";

    /** 기관 정상 처리 코드. */
    public static final String SUCCEEDED = "0000";

    /** 기관에 전문을 보내기 전 단계에서 끝난 실패. 잔액을 즉시 원복한다. */
    public static final String NOT_SENT = "W005";

    /** 모계좌에 등록했으나 아직 사용할 수 없는 기관에 대한 응답이다. */
    public static final String INACTIVE_ACQUIRER     = "W014";
    public static final String INACTIVE_ACQUIRER_MSG = "현재 사용하지 않는 연동 기관입니다.";

    /** 송금 확정 상태. WX_ADM의 확정 계약과 같은 값을 쓴다. */
    public static final String OUTCOME_SUCCESS = "성공";
    public static final String OUTCOME_FAILED  = "실패";
    public static final String OUTCOME_UNKNOWN = "미확인";

    /** 내부 응답 프레임 상한과 고객사 요청 본문 상한. 두 값이 같아야 한다. */
    public static final int FRAME = 8192;

    /** 송금 checksum 서명 접두. 고객사와 공유하는 고정 문자열이다. */
    public static final String TRANSFER_SIGNATURE = "WX-WALLET-TRANSFER-V1";

    /** 송금 요청에 허용하는 필드. 그 밖의 필드가 있으면 거절한다. */
    public static final Set<String> TRANSFER_FIELDS = Set.of("trackId", "bankCd", "accntNo", "amount",
            "sender", "holder", "note", "checksum");

    /** 거래조회 응답에 복사하는 원장 필드. */
    public static final Set<String> TRANSFER_RESULT_FIELDS = Set.of("trxId", "trackId", "status",
            "bankCd", "accntNo", "sender", "holder", "amount", "requestedAt", "createAt", "balance",
            "availableBalance");

    /** 송금 금액 상한. 전문 자릿수와 무관하게 입력 단계에서 먼저 막는다. */
    public static final long AMOUNT_MAX = 999_999_999_999_999_999L;

    /** 통신장애 재조회에서 한 번에 꺼내는 최대 건수. WX_ADM도 같은 상한을 둔다. */
    public static final int RECOVERY_LIMIT = 10;

    private WalletPolicy() {

    }

    /** HYPHEN 업체코드의 필수값, 공백·제어 문자 및 KSC5601 인코딩 가능 여부를 확인한다. */
    public static boolean isValidAcqSid(String acqSid) {

        return acqSid != null && !acqSid.isEmpty()
                && acqSid.codePoints().noneMatch(code -> Character.isWhitespace(code) || Character.isISOControl(code))
                && HYPHEN_CHARSET.newEncoder().canEncode(acqSid);
    }

    /** HYPHEN 공통 헤더의 식별코드 9바이트와 업체코드 8바이트를 확인한다. */
    public static boolean isValidHyphenHeader(String trCd, String company) {

        return trCd != null && (trCd.isEmpty() || (isValidAcqSid(trCd) && trCd.getBytes(HYPHEN_CHARSET).length <= 9))
                && isValidAcqSid(company) && company.getBytes(HYPHEN_CHARSET).length <= 8;
    }
}
