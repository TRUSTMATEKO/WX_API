package kr.tx24.wx.test;

import kr.tx24.lib.lang.MaskUtils;
import kr.tx24.lib.map.LinkedMap;
import kr.tx24.lib.map.SharedMap;
import kr.tx24.lib.map.TypeRegistry;
import kr.tx24.lib.mapper.JacksonUtils;
import kr.tx24.wx.api.hyphen.HyphenPisp;
import kr.tx24.wx.api.hyphen.KRWHead;
import kr.tx24.wx.api.rps.WalletLedgerRps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;

/** 셸에서 HYPHEN 시험 서버에 업무개시 또는 잔액조회 전문을 한 번 보낸다. */
public final class Test {

    private static final Logger logger = LoggerFactory.getLogger(Test.class);
    private static final String START  = "0800100";
    private static final String BALANCE = "0600300";

    private Test() {

    }

    /** 모계좌 ID와 전문코드를 읽어 요청과 응답을 JSON으로 출력한다. */
    public static void main(String[] args) {

        if (args.length != 2 || !args[0].matches("[A-Za-z0-9_-]{1,24}")
                || !(START.equals(args[1]) || BALANCE.equals(args[1]))) {
            System.err.println("사용법: kr.tx24.wx.test.Test <모계좌ID> <0800100|0600300>");
            System.exit(2);
        }

        int status;
        try {
            status = send(args[0], args[1]);
        } catch (SQLException | RuntimeException | ExceptionInInitializerError failure) {
            System.err.println("HYPHEN 전문 처리 실패. " + failure.getClass().getSimpleName());
            status = 1;
        }
        // TX24_LIB 백그라운드 스레드가 있어 main 반환만으로는 셸 프로세스가 끝나지 않는다.
        System.exit(status);
    }

    /** 모계좌 정보를 읽어 지정한 전문을 전송하고 결과를 출력한다. */
    private static int send(String hqId, String messageCode) throws SQLException {

        boolean balance = BALANCE.equals(messageCode);
        SharedMap<String, Object> jobMap = new WalletLedgerRps().balanceAccount(hqId);
        SharedMap<String, Object> profileMap = jobMap == null ? null
                : jobMap.getMap("upstream", TypeRegistry.MAP_SHAREDMAP_OBJECT);
        if (profileMap == null || !profileMap.getString("acqBankCd").matches("[0-9]{3}")
                || (balance && !profileMap.getString("acqAccount").matches("[0-9]{1,15}"))) {
            System.err.println("사용 중인 모계좌의 HYPHEN 기관 설정을 확인하세요.");
            return 1;
        }

        profileMap.put("env", "test");
        HyphenPisp client = new HyphenPisp(profileMap) {
            @Override
            protected byte[] execute(byte[] bytes, int timeoutMillis) {

                LinkedMap<String, Object> requestMap = LinkedMap.<String, Object>of()
                        .add("direction", "request")
                        .add("hqId", hqId)
                        .add("messageCode", messageCode)
                        .add("head", new KRWHead(bytes));
                if (balance) {
                    requestMap.add("acqAccount", MaskUtils.masking(profileMap.getString("acqAccount")));
                }
                printJson(requestMap);
                return super.execute(bytes, timeoutMillis);
            }
        };

        LinkedMap<String, Object> responseMap = balance ? client.balance() : client.startBusiness();
        printJson(LinkedMap.<String, Object>of()
                .add("direction", "response")
                .add("hqId", hqId)
                .add("messageCode", messageCode)
                .add("result", responseMap));
        return 0;
    }

    /** 셸과 애플리케이션 로그에 동일한 JSON을 출력한다. */
    private static void printJson(LinkedMap<String, Object> payloadMap) {

        String json = JacksonUtils.get().toJson(payloadMap);
        logger.info("{}", json);
        System.out.println(json);
    }
}
