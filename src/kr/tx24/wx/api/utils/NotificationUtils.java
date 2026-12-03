package kr.tx24.wx.api.utils;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;

import kr.tx24.lib.db.RecordSet;
import kr.tx24.lib.db.Retrieve;
import kr.tx24.lib.lang.DateUtils;
import kr.tx24.lib.lang.SystemUtils;
import kr.tx24.lib.map.SharedMap;
import kr.tx24.lib.redis.RedisTextUtils;
import kr.tx24.lib.redis.RedisUtils;
import kr.tx24.lib.shared.Sms;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** WX 시스템 설정의 운영 알림 수신자에게 TX24_MSG 큐로 SMS 발송을 요청한다. */
public final class NotificationUtils {

    private static final Logger logger = LoggerFactory.getLogger(NotificationUtils.class);
    private static final String BALANCE_ALERT_KEY      = "WX:API:BALANCE_ALERT:";
    private static final long   BALANCE_ALERT_INTERVAL = 600;
    private static final int    SMS_MAX_LENGTH        = 90;
    private static final String DEFAULT_PREFIX        = "Tx24";
    private static final String DEFAULT_SOURCE        = "wx";

    private NotificationUtils() {

    }

    /** 미매칭 입금과 기관 무응답이 발생하면 운영자에게 알린다. */
    public static void incident(String table, String id, String message) {

        sendSms("incidentAlertPhones", table, id, limit -> message, "");
    }

    /** 운영자가 성공 송금을 정정하면 거래번호와 처리자 ID를 알린다. */
    public static void manualTransferReversal(String trxId, String actor) {

        sendSms("alert.receiver", "TRX_TRANSFER", trxId,
                limit -> manualTransferReversalMessage(trxId, actor, limit), "");
    }

    /** SMS 길이를 맞출 때 거래번호와 처리자 ID를 끝에 보존한다. */
    private static String manualTransferReversalMessage(String trxId, String actor, int limit) {

        String summary = "타행이체불능으로 송금 성공을 실패로 정정했습니다.";
        String details = " 거래번호 " + trxId + " 처리자 " + actor;
        return limitSmsMessage(summary, limit - details.codePointCount(0, details.length())) + details;
    }

    /** 타행이체불능명세로 성공 송금이 정정되면 고객사명을 포함해 알린다. */
    public static void transferFailure(String trxId, String mchtId) {

        sendSms("alert.receiver", "TRX_TRANSFER", trxId,
                limit -> transferFailureMessage(trxId, merchantName(mchtId), limit), "");
    }

    /** 고객사 송금이 미확인으로 처리되면 시각, 고객사명, 금액과 거래번호를 알린다. */
    public static void transferUnconfirmed(String trxId, String mchtId, long amount) {

        String time = DateUtils.getCurrentTime("HH:mm");
        sendSms("incidentAlertPhones", "TRX_TRANSFER", trxId,
                limit -> transferUnconfirmedMessage(time, merchantName(mchtId), amount, trxId, limit), "");
    }

    /** 모계좌 출금이 미확인으로 처리되면 시각, 금액과 출금번호를 알린다. */
    public static void withdrawalUnconfirmed(String id, long amount) {

        incident("TRX_HQ_WITHDRAW", id, withdrawalUnconfirmedMessage(DateUtils.getCurrentTime("HH:mm"), amount, id));
    }

    /** 송금 알림의 고객사명을 원거래의 고객사 ID로 조회한다. */
    private static String merchantName(String mchtId) {

        try {
            RecordSet records = new Retrieve("MCHT").column("name").where("mchtId", mchtId).select();
            SharedMap<String, Object> nameMap = records == null ? null : records.getRow(0);
            return nameMap == null ? mchtId : nameMap.getString("name", mchtId).strip();
        } catch (RuntimeException failure) {
            logger.warn("송금 알림 고객사명 조회 실패. mchtId={}, 오류={}", mchtId, failure.getClass().getSimpleName());
            return mchtId;
        }
    }

    /** 고객사명이 길면 SMS 길이에 맞춰 줄이고 거래번호를 끝에 표시한다. */
    private static String transferFailureMessage(String trxId, String merchantName, int limit) {

        String start     = "타행이체불능명세 수신. 실패로 정정. 고객사명 ";
        String end       = " 거래번호 " + trxId;
        return withMerchantName(start, merchantName, end, limit);
    }

    /** 고객사 송금 미확인 SMS에서 금액과 거래번호를 마지막에 표시한다. */
    private static String transferUnconfirmedMessage(String time, String merchantName, long amount, String trxId, int limit) {

        String start = "송금 응답 미확인 " + time + " ";
        String end   = String.format(Locale.KOREA, " %,d원 거래번호 %s", amount, trxId);
        return withMerchantName(start, merchantName, end, limit);
    }

    /** 모계좌 출금 미확인 SMS를 구성한다. */
    private static String withdrawalUnconfirmedMessage(String time, long amount, String id) {

        return String.format(Locale.KOREA, "모계좌 출금 응답 미확인 %s %,d원 출금번호 %s", time, amount, id);
    }

    /** 고객사명이 길면 줄여 뒤에 붙는 금액과 거래번호를 보존한다. */
    private static String withMerchantName(String start, String merchantName, String end, int limit) {

        int nameLimit = limit - start.length() - end.length();
        return start + limitSmsMessage(merchantName, nameLimit) + end;
    }

    /** 송금 후 잔액이 기준 이하이면 같은 모계좌에서 10분에 한 번 알린다. */
    public static void lowBalance(String hqId, long balance) {

        sendSms("balanceAlertPhones", "HQ_ACCNT", hqId,
                limit -> String.format("모계좌 %s 잔액 부족 %,d원", hqId, balance),
                BALANCE_ALERT_KEY + hqId);
    }

    /**
     * 알림 실패는 이미 처리한 입금·송금의 결과에 영향을 주지 않는다.
     *
     * <p>발송 문구의 머리말은 시스템 설정 {@code CONFIG.msgPrefix} 가 정한다. 수신자를 읽는 같은
     * 질의에서 함께 읽어 추가 왕복을 두지 않는다.</p>
     */
    private static void sendSms(String column, String table, String id, IntFunction<String> message, String throttleKey) {

        boolean throttled = false;
        try {
            boolean property = "alert.receiver".equals(column);
            RecordSet records = new Retrieve().table("CONFIG")
                    .columns(property ? "msgPrefix,msgSource" : column + ",msgPrefix,msgSource").where("id", 1).select();
            if (records == null) throw new IllegalStateException("알림 설정 조회 실패");
            SharedMap<String, Object> configMap = records.getRow(0);
            if (configMap == null) return;
            String prefix = configMap.getString("msgPrefix").strip();
            String phones = property ? System.getProperty("alert.receiver", "") : configMap.getString(column);
            List<String> recipientsList = Arrays.stream(phones.split(",")).map(String::trim)
                    .filter(phone -> phone.matches("[0-9]{8,15}")).distinct().toList();
            if (recipientsList.isEmpty()) return;
            if (!throttleKey.isEmpty()) {
                if (!RedisTextUtils.setNx(throttleKey, "1", BALANCE_ALERT_INTERVAL)) return;
                throttled = true;
            }

            String heading      = "[" + (prefix.isEmpty() ? DEFAULT_PREFIX : prefix) + "] ";
            int    messageLimit = SMS_MAX_LENGTH - heading.codePointCount(0, heading.length());
            Sms    sms          = new Sms();
            sms.system  = configMap.getString("msgSource", DEFAULT_SOURCE).trim();
            sms.table   = table;
            sms.id      = id;
            sms.message = limitSmsMessage(heading + message.apply(messageLimit), SMS_MAX_LENGTH);
            sms.receiver.addAll(recipientsList);

            Long size = RedisUtils.lpush(SystemUtils.REDIS_STORAGE_MESSAGE, sms);
            if (size == null || size <= 0L) throw new IllegalStateException("알림 큐 적재 실패");
        } catch (RuntimeException failure) {
            if (throttled) {
                try {
                    RedisTextUtils.del(throttleKey);
                } catch (RuntimeException cleanupFailure) {
                    logger.info("잔액 알림 간격 초기화 실패: 대상={}, 오류={}", id, cleanupFailure.getClass().getSimpleName());
                }
            }
            logger.error("운영 알림 큐 적재 실패: 구분={}, 대상={}, 오류={}", table, id, failure.getClass().getSimpleName());
        }
    }

    /** SMS 본문은 유니코드 문자 기준 90자까지 보낸다. */
    private static String limitSmsMessage(String message, int maxLength) {

        if (maxLength <= 0) return "";
        if (message.codePointCount(0, message.length()) <= maxLength) return message;

        return message.substring(0, message.offsetByCodePoints(0, maxLength - 1)) + "…";
    }
}
