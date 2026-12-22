package com.hakira.ledger.entry.chain;

import com.hakira.ledger.entry.dto.chain.MerkleStep;

import java.util.ArrayList;
import java.util.List;

/**
 * PHASE2-07 Merkle 树（二叉；奇数层最后一个节点与自身配对复制；SHA-256 哈希）。
 */
public final class MerkleTree {

    private MerkleTree() {
    }

    public static String root(List<String> leaves) {
        if (leaves == null || leaves.isEmpty()) {
            return "";
        }
        List<String> level = new ArrayList<>(leaves);
        while (level.size() > 1) {
            List<String> next = new ArrayList<>();
            for (int i = 0; i < level.size(); i += 2) {
                String left = level.get(i);
                String right = i + 1 < level.size() ? level.get(i + 1) : left;
                next.add(ChainHasher.sha256(left + right));
            }
            level = next;
        }
        return level.get(0);
    }

    /** 生成 index 处叶子的 Merkle 证明（position=兄弟节点位置 LEFT/RIGHT）。 */
    public static List<MerkleStep> proof(List<String> leaves, int index) {
        List<MerkleStep> steps = new ArrayList<>();
        if (leaves == null || leaves.isEmpty() || index < 0 || index >= leaves.size()) {
            return steps;
        }
        List<String> level = new ArrayList<>(leaves);
        int idx = index;
        while (level.size() > 1) {
            int sibling = (idx % 2 == 0) ? idx + 1 : idx - 1;
            String siblingHash = (sibling < level.size() && sibling >= 0) ? level.get(sibling) : level.get(idx);
            MerkleStep step = new MerkleStep();
            step.setPosition(idx % 2 == 0 ? "RIGHT" : "LEFT");
            step.setHash(siblingHash);
            steps.add(step);
            List<String> next = new ArrayList<>();
            for (int i = 0; i < level.size(); i += 2) {
                String left = level.get(i);
                String right = i + 1 < level.size() ? level.get(i + 1) : left;
                next.add(ChainHasher.sha256(left + right));
            }
            level = next;
            idx = idx / 2;
        }
        return steps;
    }

    /** 用叶子与证明路径重算根，与给定 root 比较。 */
    public static boolean verify(String leafHash, List<MerkleStep> steps, String root) {
        if (leafHash == null || root == null) {
            return false;
        }
        String current = leafHash;
        if (steps != null) {
            for (MerkleStep step : steps) {
                current = "LEFT".equals(step.getPosition())
                        ? ChainHasher.sha256(step.getHash() + current)
                        : ChainHasher.sha256(current + step.getHash());
            }
        }
        return current.equals(root);
    }
}
