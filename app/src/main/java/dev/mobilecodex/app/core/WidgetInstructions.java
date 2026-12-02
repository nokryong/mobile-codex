package dev.mobilecodex.app.core;

/** Output schema only: the app owns all rendering and interactions. */
public final class WidgetInstructions {
    private WidgetInstructions(){}
    public static String forEnabled(boolean enabled){
        if(!enabled)return "";
        return "\n\n"+"""
            사용자에게 계산기, 체크리스트, 선택지 비교 또는 간단한 그래프가 도움이 될 때만 선택적으로 mobile-widget 코드 블록에 JSON 객체 한 개를 출력할 수 있습니다. 코드 블록은 완성된 응답에 한 번 렌더링됩니다. HTML, JavaScript, 외부 주소, 실행 명령 및 네이티브 도구 호출은 지원하지 않습니다.
            형식:
            {"kind":"calculator","title":"계산","inputs":[{"id":"x","label":"수량","min":0,"max":100,"step":1,"value":10,"unit":"개"}],"outputs":[{"label":"합계","expr":["*",["ref","x"],500],"unit":"원"}]}
            {"kind":"checklist","title":"체크리스트","items":["첫 단계","둘째 단계"]}
            {"kind":"choice","title":"비교","options":[{"label":"A","detail":"A 설명"},{"label":"B","detail":"B 설명"}]}
            {"kind":"bar","title":"그래프","rows":[{"label":"A","value":10},{"label":"B","value":20}]}
            계산기 수식은 유한한 숫자, ["ref","입력ID"], 이항 + - * / min max, 단항 round abs만 사용합니다. 최대 입력 8개, 출력 6개, 체크 항목 20개, 선택지 12개, 그래프 행 24개, JSON 전체 16 KiB. 실제 기능을 지원하지 않는 위젯을 흉내 내거나 자동 동작·전송을 주장하지 마세요.
            """;
    }
}
