package com.hakira.ledger.entry.controller;

import com.hakira.common.pojo.common.PageResult;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.entry.dto.chain.ChainAnchorRequest;
import com.hakira.ledger.entry.dto.chain.ChainAnchorResponse;
import com.hakira.ledger.entry.dto.chain.ChainBlockDetail;
import com.hakira.ledger.entry.dto.chain.ChainBlockView;
import com.hakira.ledger.entry.dto.chain.ChainReconcileView;
import com.hakira.ledger.entry.dto.chain.ChainRecordProof;
import com.hakira.ledger.entry.dto.chain.ChainVerifyResult;
import com.hakira.ledger.entry.service.ChainService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * PHASE2-07 区块链存证接口（本地哈希账本 + Merkle 锚定；后续接 FISCO BCOS）。
 */
@Tag(name = "区块链存证",
        description = "PHASE2-07 存证：哈希链出块（凭证/审计/期间）、区块与记录查询、Merkle 证明、全链校验与链上链下对账（过渡方案，链上只存哈希）")
@RestController
@RequestMapping("/chain")
@RequiredArgsConstructor
public class ChainController {

    private final ChainService chainService;

    @Operation(summary = "出块锚定（存证）",
            description = "把尚未存证的凭证（及可选审计事件、期间当前状态快照）打包，生成记录叶子与 Merkle 根，并追加一个哈希链区块。"
                    + "请求体可省略：缺省锚定全部未存证凭证；传 period（yyyyMM）则只锚定该期间凭证并追加该期间当前状态快照（PERIOD，bizKey=期间@状态）；"
                    + "includeAudit=true 同时锚定未存证审计事件；limit 为每类最多打包记录数（默认 500，最大 2000）。"
                    + "区块只存哈希（业务明细仍在账务表），后续接 FISCO BCOS 时区块哈希交由外部锚定。")
    @PostMapping("/anchor")
    public Result<ChainAnchorResponse> anchor(
            @RequestBody(description = "可选：{period, includeAudit, limit}；省略则锚定全部未存证凭证")
            @org.springframework.web.bind.annotation.RequestBody(required = false) ChainAnchorRequest request) {
        return Result.returnSuccess(chainService.anchor(request));
    }

    @Operation(summary = "区块列表", description = "按高度倒序分页查询哈希链区块（高度、区块哈希、前块哈希、Merkle 根、类型、记录数、出块时间）。")
    @GetMapping("/blocks")
    public Result<PageResult<ChainBlockView>> blocks(
            @Parameter(description = "页码（从 1 开始）", example = "1")
            @RequestParam(value = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数（1-200）", example = "20")
            @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.returnSuccess(chainService.blocks(page, size));
    }

    @Operation(summary = "区块详情", description = "返回区块头与该块的存证记录（按块内序号 / Merkle 叶序升序）。")
    @GetMapping("/blocks/{height}")
    public Result<ChainBlockDetail> block(
            @Parameter(description = "区块高度", example = "1")
            @PathVariable("height") long height) {
        return Result.returnSuccess(chainService.blockDetail(height));
    }

    @Operation(summary = "存证记录与 Merkle 证明",
            description = "按记录类型与业务键查询最新存证记录：返回区块/Merkle 根、Merkle 证明路径（重算根验证 proofValid），"
                    + "并重算当前账簿数据的载荷哈希与存证哈希比对（currentMatches）。VOUCHER=entry_id；AUDIT_EVENT=log_id；PERIOD=期间@状态（如 202612@OPEN，URL 中 @ 可直接使用）。")
    @GetMapping("/records/{recordType}/{bizKey}")
    public Result<ChainRecordProof> proof(
            @Parameter(description = "记录类型：VOUCHER / AUDIT_EVENT / PERIOD", example = "VOUCHER")
            @PathVariable("recordType") String recordType,
            @Parameter(description = "业务键：entry_id / log_id / 期间@状态", example = "20261215145544602773")
            @PathVariable("bizKey") String bizKey) {
        return Result.returnSuccess(chainService.proof(recordType, bizKey));
    }

    @Operation(summary = "全量存证校验",
            description = "校验整条哈希链（前驱哈希/区块哈希重算/Merkle 根/记录数），并逐条重算已存证凭证与审计事件的哈希、当前期间状态快照的哈希；"
                    + "返回 valid、chainValid、匹配/不一致数量、问题明细 issues（VOUCHER_MISMATCH 等）、未存证数量与尚未存证的期间。只读。")
    @GetMapping("/verify")
    public Result<ChainVerifyResult> verify() {
        return Result.returnSuccess(chainService.verify());
    }

    @Operation(summary = "链上/链下对账",
            description = "执行全量校验并把结果记入 chain_reconcile：链完整性、存证凭证与当前账簿匹配数/不一致数、未存证凭证数；"
                    + "结论 PASS=哈希链完整且无任何哈希不一致（未存证项仅提示）；FAIL=链被改写或存在哈希不一致。")
    @PostMapping("/reconcile")
    public Result<ChainReconcileView> reconcile() {
        return Result.returnSuccess(chainService.reconcile());
    }

    @Operation(summary = "对账历史", description = "按对账时间倒序返回链上链下对账记录（默认 50，最多 200）。")
    @GetMapping("/reconciles")
    public Result<List<ChainReconcileView>> reconciles(
            @Parameter(description = "最多返回条数（1-200）", example = "50")
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return Result.returnSuccess(chainService.reconciles(limit));
    }
}
