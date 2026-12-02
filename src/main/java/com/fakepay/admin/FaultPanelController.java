package com.fakepay.admin;

import com.fakepay.admin.AdminApiController.FaultView;
import com.fakepay.domain.OpType;
import com.fakepay.fault.FaultConfig;
import com.fakepay.fault.FaultInjectionService;
import com.fakepay.fault.FaultPreset;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** P-02 장애 주입 패널(서버 렌더링). 같은 상태를 JSON 관리 API(/pg/admin/faults)로도 바꿀 수 있다. */
@Controller
public class FaultPanelController {

    private final FaultInjectionService faults;

    public FaultPanelController(FaultInjectionService faults) {
        this.faults = faults;
    }

    @GetMapping("/")
    public String root() {
        return "redirect:/admin/faults";
    }

    @GetMapping("/admin/faults")
    public String panel(Model model) {
        List<FaultView> rows = faults.snapshot().entrySet().stream()
                .map(e -> FaultView.of(e.getKey(), e.getValue())).toList();
        model.addAttribute("rows", rows);
        model.addAttribute("presets", FaultPreset.values());
        model.addAttribute("allNormal", rows.stream().allMatch(r -> "ok".equals(r.severity())));
        model.addAttribute("holdDown", faults.holdDown());
        return "faults";
    }

    @PostMapping("/admin/faults/{type}")
    public String save(@PathVariable String type,
                       @RequestParam(defaultValue = "0") double delaySeconds,
                       @RequestParam(defaultValue = "0") int failureRatePercent,
                       @RequestParam(defaultValue = "false") boolean noResponse,
                       @RequestParam(defaultValue = "false") boolean dropBeforeProcessing) {
        faults.set(AdminApiController.parseType(type),
                new FaultConfig(delaySeconds, failureRatePercent, noResponse, noResponse && dropBeforeProcessing));
        return "redirect:/admin/faults";
    }

    @PostMapping("/admin/faults/preset")
    public String preset(@RequestParam String preset, @RequestParam(required = false) List<String> types) {
        List<OpType> targets = types == null || types.isEmpty()
                ? List.of(OpType.values())
                : types.stream().map(AdminApiController::parseType).toList();
        faults.applyPreset(AdminApiController.parsePreset(preset), targets);
        return "redirect:/admin/faults";
    }
}
