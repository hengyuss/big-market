package com.hengyuss.api.dto;

import java.io.Serializable;
import lombok.Data;

@Data
public class ActivitySkuStockReplayRequestDTO implements Serializable {

    private static final long serialVersionUID = 5536128212730844538L;

    private Long activityId;

    private Long sku;
}
