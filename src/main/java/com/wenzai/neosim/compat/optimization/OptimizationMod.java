package com.wenzai.neosim.compat.optimization;

// 一条优化模组兼容记录：只用于启动报告与排障提示，不参与游戏逻辑
// scope 表示模组作用端，risk 表示同装时的兼容结论；note 只在需要人看时打进日志
public record OptimizationMod(String modId, String displayName, Scope scope, Risk risk, String note)
{
	// 模组作用端：客户端 / 服务端 / 双端
	public enum Scope
	{
		CLIENT, SERVER, BOTH
	}

	// 兼容结论：无需处理 / 需要观察 / 不建议同装
	public enum Risk
	{
		SAFE, CAUTION, CONFLICT
	}
}
