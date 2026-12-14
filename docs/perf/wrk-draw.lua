local threads = {}
local next_thread_id = 0

-- wrk 的每个线程拥有独立 Lua 状态。
-- setup 在主线程执行，用于给工作线程分配唯一编号。
function setup(thread)
	thread:set("thread_id", next_thread_id)
	next_thread_id = next_thread_id + 1
	table.insert(threads, thread)
end

function init(args)
	-- 启动命令通过 “-- 线程数 延迟毫秒” 传入。
	configured_thread_count = tonumber(args[1]) or 1
	configured_delay_ms = tonumber(args[2]) or 0

	request_count = 0
	response_count = 0
	http_status_error_count = 0
	business_error_count = 0
	unexpected_award_count = 0
end

-- 标准 wrk 没有固定到达率。
-- 该延迟只能降低发送速度，实际 QPS 还会受到服务响应时间影响。
function delay()
	return configured_delay_ms
end

function request()
	-- 多线程交错使用1000个测试用户。
	-- 例如2线程时：
	--   线程0：0、2、4……
	--   线程1：1、3、5……
	local user_no = (request_count * configured_thread_count + thread_id) % 1000

	local user_id = string.format("perf980-%06d", user_no)
	local body = string.format('{"userId":"%s","activityId":980001}', user_id)

	request_count = request_count + 1

	return wrk.format("POST", "/api/v1/raffle/activity/draw", {
		["Content-Type"] = "application/json",
	}, body)
end

function response(status, headers, body)
	response_count = response_count + 1

	if status ~= 200 then
		http_status_error_count = http_status_error_count + 1
		return
	end

	-- HTTP 200 不代表业务成功，必须检查业务码。
	if not string.match(body, '"code"%s*:%s*"0000"') then
		business_error_count = business_error_count + 1
		return
	end

	-- 本压测策略只有奖品101，出现其他奖品就是配置或缓存异常。
	if not string.match(body, '"awardId"%s*:%s*101') then
		unexpected_award_count = unexpected_award_count + 1
	end
end

-- 汇总每个工作线程中彼此隔离的计数器。
function done(summary, latency, requests)
	local total_requests = 0
	local total_responses = 0
	local total_http_errors = 0
	local total_business_errors = 0
	local total_unexpected_awards = 0

	for _, thread in ipairs(threads) do
		total_requests = total_requests + (thread:get("request_count") or 0)
		total_responses = total_responses + (thread:get("response_count") or 0)
		total_http_errors = total_http_errors + (thread:get("http_status_error_count") or 0)
		total_business_errors = total_business_errors + (thread:get("business_error_count") or 0)
		total_unexpected_awards = total_unexpected_awards + (thread:get("unexpected_award_count") or 0)
	end

	io.write("\n业务校验统计\n")
	io.write(string.format("发出请求: %d\n", total_requests))
	io.write(string.format("收到响应: %d\n", total_responses))
	io.write(string.format("HTTP状态异常: %d\n", total_http_errors))
	io.write(string.format("业务码异常: %d\n", total_business_errors))
	io.write(string.format("非101奖品: %d\n", total_unexpected_awards))
end
