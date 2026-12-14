package com.hengyuss.test.infrastructure.repository;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cn.bugstack.middleware.db.router.strategy.IDBRouterStrategy;
import com.hengyuss.domain.award.model.aggregate.GiveOutPrizesAggregate;
import com.hengyuss.domain.award.model.entity.UserAwardRecordEntity;
import com.hengyuss.domain.award.model.entity.UserCreditAwardEntity;
import com.hengyuss.domain.award.model.valobj.AwardStateVO;
import com.hengyuss.infrastructure.dao.IUserAwardRecordDao;
import com.hengyuss.infrastructure.dao.IUserCreditAccountDao;
import com.hengyuss.infrastructure.dao.po.UserAwardRecordPO;
import com.hengyuss.infrastructure.repository.AwardRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

public class AwardRepositoryBatchTest {

    private static final int DATABASE_COUNT = 2;
    private static final int TABLE_COUNT = 4;

    @Test
    public void shouldUseOneTransactionPerDatabaseAndStableLockOrder() {
        IDBRouterStrategy dbRouter = mock(IDBRouterStrategy.class);
        TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);
        IUserAwardRecordDao userAwardRecordDao = mock(IUserAwardRecordDao.class);
        IUserCreditAccountDao userCreditAccountDao = mock(IUserCreditAccountDao.class);
        TransactionStatus transactionStatus = mock(TransactionStatus.class);

        when(dbRouter.dbCount()).thenReturn(DATABASE_COUNT);
        when(dbRouter.tbCount()).thenReturn(TABLE_COUNT);
        when(userAwardRecordDao.updateAwardRecordCompletedState(any()))
            .thenReturn(1);
        when(userCreditAccountDao.updateAddAmount(any())).thenReturn(1);
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(transactionStatus);
        });

        AwardRepository repository = new AwardRepository();
        ReflectionTestUtils.setField(repository, "dbRouter", dbRouter);
        ReflectionTestUtils.setField(
            repository, "transactionTemplate", transactionTemplate);
        ReflectionTestUtils.setField(
            repository, "userAwardRecordDao", userAwardRecordDao);
        ReflectionTestUtils.setField(
            repository, "userCreditAccountDao", userCreditAccountDao);

        List<String> users = usersAcrossBothDatabases();
        List<GiveOutPrizesAggregate> aggregates = new ArrayList<>();
        for (int i = users.size() - 1; i >= 0; i--) {
            aggregates.add(aggregate(users.get(i), "order-" + i));
        }

        repository.saveGiveOutPrizesAggregateBatch(aggregates);

        verify(transactionTemplate, times(2)).execute(any());
        verify(dbRouter).setDBKey(1);
        verify(dbRouter).setDBKey(2);
        verify(dbRouter, times(5)).doRouter(any());
        verify(dbRouter, times(2)).clear();
        verify(userCreditAccountDao, times(5)).updateAddAmount(any());

        ArgumentCaptor<UserAwardRecordPO> awardCaptor =
            ArgumentCaptor.forClass(UserAwardRecordPO.class);
        verify(userAwardRecordDao, times(5))
            .updateAwardRecordCompletedState(awardCaptor.capture());

        List<String> actualLockOrder = new ArrayList<>();
        for (UserAwardRecordPO awardRecordPO : awardCaptor.getAllValues()) {
            actualLockOrder.add(
                awardRecordPO.getUserId() + "/" + awardRecordPO.getOrderId());
        }

        List<GiveOutPrizesAggregate> expectedAggregates =
            new ArrayList<>(aggregates);
        expectedAggregates.sort(
            Comparator
                .comparingInt(
                    (GiveOutPrizesAggregate aggregate) ->
                        databaseIndex(aggregate.getUserId()))
                .thenComparing(GiveOutPrizesAggregate::getUserId)
                .thenComparing(
                    aggregate -> aggregate.getUserAwardRecord().getOrderId()));
        List<String> expectedLockOrder = new ArrayList<>();
        for (GiveOutPrizesAggregate aggregate : expectedAggregates) {
            expectedLockOrder.add(
                aggregate.getUserId()
                    + "/"
                    + aggregate.getUserAwardRecord().getOrderId());
        }
        assertEquals(expectedLockOrder, actualLockOrder);
    }

    private List<String> usersAcrossBothDatabases() {
        List<String> databaseOneUsers = new ArrayList<>();
        List<String> databaseTwoUsers = new ArrayList<>();
        for (int i = 0;
            databaseOneUsers.size() < 3 || databaseTwoUsers.size() < 2;
            i++) {
            String userId = String.format("batch-user-%04d", i);
            if (1 == databaseIndex(userId) && databaseOneUsers.size() < 3) {
                databaseOneUsers.add(userId);
            } else if (2 == databaseIndex(userId)
                && databaseTwoUsers.size() < 2) {
                databaseTwoUsers.add(userId);
            }
        }

        List<String> users = new ArrayList<>(databaseOneUsers);
        users.addAll(databaseTwoUsers);
        return users;
    }

    private GiveOutPrizesAggregate aggregate(String userId, String orderId) {
        UserAwardRecordEntity awardRecord =
            GiveOutPrizesAggregate.buildDistributeUserAwardRecordEntity(
                userId, orderId, 101, AwardStateVO.complete);
        UserCreditAwardEntity creditAward =
            GiveOutPrizesAggregate.buildUserCreditAwardEntity(
                userId, BigDecimal.ONE);
        return GiveOutPrizesAggregate.builder()
            .userId(userId)
            .userAwardRecord(awardRecord)
            .userCreditAwardEntity(creditAward)
            .build();
    }

    private int databaseIndex(String userId) {
        int routingSize = DATABASE_COUNT * TABLE_COUNT;
        int hash = userId.hashCode();
        int routingIndex = (routingSize - 1) & (hash ^ (hash >>> 16));
        return routingIndex / TABLE_COUNT + 1;
    }
}
