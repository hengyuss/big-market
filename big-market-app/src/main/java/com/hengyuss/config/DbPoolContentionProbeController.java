package com.hengyuss.config;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.hengyuss.infrastructure.dao.IUserCreditAccountDao;
import com.hengyuss.infrastructure.dao.po.UserCreditAccountPO;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 仅用于本地复现“数据库行锁等待 -> 热分片连接池耗尽”。
 *
 * <p>探针固定路由到测试用户，只执行积分 +0 并强制回滚，不接受外部 SQL 或用户参数。
 * 生产环境必须保持 {@code app.config.db-pool-probe-enabled=false}。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/${app.config.api-version}/admin/db-pool-probe")
@ConditionalOnProperty(
    prefix = "app.config",
    name = "db-pool-probe-enabled",
    havingValue = "true")
public class DbPoolContentionProbeController {

    private static final String PROBE_USER_ID = "xiaofuge";

    @Resource
    private IDBRouterStrategy dbRouter;

    @Resource
    private TransactionTemplate transactionTemplate;

    @Resource
    private IUserCreditAccountDao userCreditAccountDao;

    @PostMapping("/contend")
    public ResponseEntity<Map<String, Object>> contend(
        @RequestHeader("X-Operator") String operator) {

        validateOperator(operator);
        long startTime = System.currentTimeMillis();

        try {
            // 必须在开启事务前确定数据源，否则事务可能先绑定默认库连接。
            dbRouter.doRouter(PROBE_USER_ID);

            Integer updateCount = transactionTemplate.execute(status -> {
                UserCreditAccountPO account = new UserCreditAccountPO();
                account.setUserId(PROBE_USER_ID);
                account.setTotalAmount(BigDecimal.ZERO);
                account.setAvailableAmount(BigDecimal.ZERO);

                int count = userCreditAccountDao.updateAddAmount(account);

                // 即使 SQL 执行完成也不保留实验写入。
                status.setRollbackOnly();
                return count;
            });

            if (null == updateCount || 1 != updateCount) {
                throw new IllegalStateException(
                    "测试积分账户不存在或更新异常，updateCount:" + updateCount);
            }

            long elapsedMs = System.currentTimeMillis() - startTime;
            log.warn(
                "数据库连接池争用探针执行完成 operator:{} userId:{} elapsedMs:{}",
                operator,
                PROBE_USER_ID,
                elapsedMs);

            return ResponseEntity.ok(buildResult(true, elapsedMs, null));
        } catch (RuntimeException e) {
            long elapsedMs = System.currentTimeMillis() - startTime;
            log.warn(
                "数据库连接池争用探针执行失败 operator:{} userId:{} elapsedMs:{} error:{}",
                operator,
                PROBE_USER_ID,
                elapsedMs,
                e.getMessage());

            return ResponseEntity
                .status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(buildResult(false, elapsedMs, e.getMessage()));
        } finally {
            dbRouter.clear();
        }
    }

    private Map<String, Object> buildResult(
        boolean success,
        long elapsedMs,
        String error) {

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", success);
        result.put("userId", PROBE_USER_ID);
        result.put("elapsedMs", elapsedMs);
        if (null != error) {
            result.put("error", error);
        }
        return result;
    }

    private void validateOperator(String operator) {
        if (StringUtils.isBlank(operator)) {
            throw new IllegalArgumentException("X-Operator 不能为空");
        }
    }
}
