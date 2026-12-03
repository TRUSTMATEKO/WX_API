import kr.tx24.lib.inter.INet;
import kr.tx24.lib.lang.MaskUtils;
import kr.tx24.lib.map.LinkedMap;
import kr.tx24.lib.mapper.JacksonUtils;

import java.util.List;

/** TX24_EXT를 통해 HYPHEN 개발 환경의 예금주 또는 모계좌 잔액을 조회한다. */
public final class HyphenInet {

    private static final String EXT_HOST = "192.168.77.11";
    private static final int    EXT_PORT = 10013;
    private static final int    TIMEOUT  = 20_000;

    private static final String KEY2           = "kkUR3MirWa3ADC12";
    private static final String FCS_COMPANY    = "FCS29212";
    private static final String HOLDER_BANK    = "020";
    private static final String HOLDER_ACCOUNT = "1002735519320";
    private static final String FIRM_COMPANY   = "03551891";
    private static final String MASTER_BANK    = "035";
    private static final String MASTER_ACCOUNT = "700103112545";

    /** 전문코드 한 개를 받아 요청과 응답을 JSON으로 출력한다. */
    public static void main(String[] args) {

        int status = 1;
        try {
            status = run(args);
        } catch (RuntimeException | ExceptionInInitializerError failure) {
            System.err.println("INet 처리 실패. " + failure.getClass().getSimpleName());
        }
        // TX24_LIB 백그라운드 스레드가 남아 있어 셸 프로세스를 명시적으로 종료한다.
        System.exit(status);
    }

    /** TX24_EXT의 예금주·잔액조회 경로 중 하나를 호출한다. */
    private static int run(String[] args) {

        if (args.length != 1 || !args[0].matches("(?i:FCS)|0600400|0600300")) {
            System.err.println("사용법: java -cp '.:lib/*' HyphenInet <FCS|0600400|0600300>");
            return 2;
        }

        boolean balance = "0600300".equals(args[0]);
        String code     = balance ? "0600300" : "0600400";
        String target   = balance ? "/ext/pisp/balance/HYPHEN" : "/ext/pisp/holder/HYPHEN";
        String company  = balance ? FIRM_COMPANY : FCS_COMPANY;
        String bank     = balance ? MASTER_BANK : HOLDER_BANK;
        String account  = balance ? MASTER_ACCOUNT : HOLDER_ACCOUNT;
        String bankKey  = balance ? "acqBankCd" : "recvBankCd";
        String acctKey  = balance ? "acqAccount" : "recvAccount";

        INet request = new INet()
                           .head("target", target)
                           .head("development", true)
                           .data("acqSid", company)
                           .data("acqKey2", KEY2)
                           .data(bankKey, bank)
                           .data(acctKey, account);
        printJson(LinkedMap.<String, Object>of()
                .add("direction", "request")
                .add("destination", EXT_HOST + ":" + EXT_PORT)
                .add("messageCode", code)
                .add("target", target)
                .add("development", true)
                .add("acqSid", company)
                .add(bankKey, bank)
                .add(acctKey, MaskUtils.masking(account)));

        INet.INMessage response = request.connect(EXT_HOST, EXT_PORT, TIMEOUT);
        boolean received = response.successful();
        String resultCode = received ? response.data().getString("acqResultCd") : "";
        LinkedMap<String, Object> responseMap = LinkedMap.<String, Object>of()
                .add("direction", "response")
                .add("messageCode", code)
                .add("inetResult", received)
                .add("inetMessage", response.head().getString("message", ""));
        if (received) {
            copyFields(response.data(), responseMap, List.of("acqResultCd", "acqResultMsg", "acqTrxId", "acqTrxDate"));
        }
        boolean success = "0000".equals(resultCode);
        if (success) {
            copyFields(response.data(), responseMap, balance ? List.of("balance", "availableBalance") : List.of("holder"));
        }
        printJson(responseMap);
        return success ? 0 : 1;
    }

    /** 응답에서 필요한 결과 항목만 선택한다. */
    private static void copyFields(INet.INMap fromMap, LinkedMap<String, Object> toMap, List<String> fieldList) {

        for (String field : fieldList) {
            Object value = fromMap.get(field);
            if (value != null) {
                toMap.put(field, value);
            }
        }
    }

    /** INet 요청 또는 응답의 점검 항목을 셸에 표시한다. */
    private static void printJson(LinkedMap<String, Object> dataMap) {

        System.out.println(JacksonUtils.get().toJson(dataMap));
    }
}
