package com.example.api.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.api.entity.ProductEntity;
import com.example.api.dto.CategoryStockView;

@Mapper
public interface ProductMapper extends BaseMapper<ProductEntity> {

    @Select("SELECT * FROM product WHERE id = #{id} FOR UPDATE")
    ProductEntity selectByIdForUpdate(@Param("id") Integer id);

    // 活动依赖商品当前信息和库存池，保留活动关联的商品以免破坏活动与退款流程。
    @Select("SELECT EXISTS (SELECT 1 FROM seckill_activity WHERE product_id = #{id})")
    boolean hasSeckillActivities(@Param("id") Integer id);

    @Delete("DELETE FROM cart WHERE product_id = #{id}")
    int deleteCartItems(@Param("id") Integer id);

    @Delete("DELETE FROM product_favorite WHERE product_id = #{id}")
    int deleteFavorites(@Param("id") Integer id);

    // 商品、头像、历史订单和通知都可能引用同一图片；最后一个引用释放后才能清理对象。
    @Select("""
        SELECT EXISTS (SELECT 1 FROM product WHERE main_image = #{imageUrl})
            OR EXISTS (SELECT 1 FROM user WHERE avatar_url = #{imageUrl})
            OR EXISTS (SELECT 1 FROM order_item WHERE product_image = #{imageUrl})
            OR EXISTS (SELECT 1 FROM product_notification WHERE product_image = #{imageUrl})
            OR EXISTS (SELECT 1 FROM product_notification_event WHERE product_image = #{imageUrl})
        """)
    boolean isImageReferenced(@Param("imageUrl") String imageUrl);

    // 已用过的全部分类（去重）
    @Select("SELECT DISTINCT category FROM product ORDER BY category")
    List<String> selectCategories();

    // 与销量的时间范围无关，汇总当前所有商品；空分类合并为未分类。
    @Select("""
        SELECT NULLIF(TRIM(category), '') AS category, COALESCE(SUM(stock), 0) AS stock_quantity
        FROM product GROUP BY NULLIF(TRIM(category), '')
        ORDER BY category
        """)
    List<CategoryStockView> fetchCategoryStocks();

    // 有上架商品的分类（前台筛选用，避免点进去是空列表）
    @Select("SELECT DISTINCT category FROM product WHERE status = 1 ORDER BY category")
    List<String> selectOnSaleCategories();

    // 下单扣库存：条件里带上“在售且库存够”，判断和扣减在同一条 SQL 里完成，并发下单不会超卖
    @Update("UPDATE product SET stock = stock - #{quantity} WHERE id = #{id} AND status = 1 AND stock >= #{quantity}")
    int deductStock(@Param("id") Integer id, @Param("quantity") Integer quantity);

    // 取消订单回补库存
    @Update("UPDATE product SET stock = stock + #{quantity} WHERE id = #{id}")
    int restoreStock(@Param("id") Integer id, @Param("quantity") Integer quantity);

    // CAST 避免无符号库存与负增量运算时下溢；校验与修改在同一条 SQL 中执行。
    @Update("UPDATE product SET stock = CAST(stock AS SIGNED) + #{delta} "
        + "WHERE id = #{id} AND CAST(stock AS SIGNED) + #{delta} BETWEEN 0 AND 2147483647")
    int adjustStock(@Param("id") Integer id, @Param("delta") Integer delta);

    // 支付成功后累加销量：只算付了款的
    @Update("UPDATE product SET sales = sales + #{quantity} WHERE id = #{id}")
    int addSales(@Param("id") Integer id, @Param("quantity") Integer quantity);

    // 退款扣回销量。sales 是无符号列，减成负数会直接报错，所以最多减到 0
    @Update("UPDATE product SET sales = sales - LEAST(sales, #{quantity}) WHERE id = #{id}")
    int subtractSales(@Param("id") Integer id, @Param("quantity") Integer quantity);

}
