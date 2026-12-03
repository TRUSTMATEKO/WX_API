package kr.tx24.wx.api.utils;

import java.util.Locale;

import kr.tx24.lib.lang.DateUtils;
import kr.tx24.lib.map.SharedMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 미매칭 입금을 운영자에게 알린다.
 *
 * <p>입금은 들어왔는데 어느 Wallet 인지 정하지 못한 상태다. 그대로 두면 고객사는 돈이 들어오지 않은
 * 것으로 보인다. 그래서 로그에 경고를 남기고 지정한 수신자에게 SMS 를 보낸다. 운영자가 본사 입금
 * 화면에서 Wallet 을 지정하면 그때 반영된다.</p>
 *
 * <p>발송은 기존 TX24_MSG 큐를 쓴다. 큐가 막혀도 입금 기록은 이미 끝난 일이므로 예외를 올리지 않고
 * 로그만 남긴다. 알림 실패가 원장을 되돌리게 하지 않는다.</p>
 *
 * <p>은행 문자 미매칭 알림에는 은행 약칭, 모계좌번호 뒤 네 자리, 입금시각, 입금자명과 금액을 담는다.</p>
 */
public final class DepositAlert {

    private static final Logger logger = LoggerFactory.getLogger(DepositAlert.class);

    private DepositAlert() {

    }

    /**
     * 미매칭 입금 한 건을 경고로 남기고 지정 수신자에게 SMS 를 보낸다.
     *
     * @param depositId   WX 입금번호
     * @param sourceType  {@code sms} 또는 {@code va}
     * @param noticeMap   검증한 입금 통지 정보
     * @param bankName    모계좌 은행 표시명
     */
    public static void mismatch(String depositId, String sourceType, SharedMap<String, Object> noticeMap,
            String bankName, String trace) {

        String occurredAt = noticeMap.getString("occurredAt");
        long   amount     = noticeMap.getLong("amount");
        logger.warn("입금자명 확인 불일치, 미매칭으로 두었다: depositId={}, 경로={}, 입금시각={}, 금액={}원, trace={}",
                depositId, sourceType, occurredAt, amount, trace);

        String message = "sms".equals(sourceType) ? smsMessage(noticeMap, bankName)
                : String.format(Locale.KOREA, "입금 미매칭(가상계좌) 입금번호 %s %,d원", depositId, amount);
        NotificationUtils.incident("TRX_DEPOSIT", depositId, message);
    }

    /** 은행 문자 미매칭 알림 본문을 구성한다. 공통 메시지 머리말은 발송 시 붙인다. */
    private static String smsMessage(SharedMap<String, Object> noticeMap, String bankName) {

        String bankLabel = bankName.strip().replaceFirst("^(.+)은행$", "$1");
        String account   = noticeMap.getString("hqAccntNo").replace("-", "");
        String suffix    = account.substring(Math.max(0, account.length() - 4));
        String time      = DateUtils.toString(DateUtils.getDate(noticeMap.getString("occurredAt")), "HH:mm");
        return String.format(Locale.KOREA, "입금 미매칭 %s %s %s %s %,d원", bankLabel, suffix, time,
                noticeMap.getString("depositName"), noticeMap.getLong("amount"));
    }
}
