package com.restaurantpos.localapi.inventory;

import com.restaurantpos.localapi.auth.CurrentActor;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.inventory.InventoryDtos.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {
 private final JdbcTemplate jdbc;
 private final InventoryValuationService valuation;

 public InventoryService(JdbcTemplate jdbc, InventoryValuationService valuation){
  this.jdbc=jdbc;
  this.valuation=valuation;
 }

 @Transactional(readOnly=true)
 public List<BalanceView> listBalances(String search,boolean lowStockOnly,int requestedLimit){
  int limit=Math.max(1,Math.min(requestedLimit,300));
  StringBuilder sql=new StringBuilder("""
   SELECT p.id,p.product_no,p.name,p.unit,b.quantity_on_hand,b.minimum_quantity,
          b.average_unit_cost,b.inventory_value,b.updated_at
   FROM inventory_balances b JOIN products p ON p.id=b.product_id
   WHERE p.stock_tracked=TRUE
   """);
  java.util.ArrayList<Object> args=new java.util.ArrayList<>();
  if(search!=null&&!search.isBlank()){sql.append(" AND (lower(p.name) LIKE ? OR CAST(p.product_no AS TEXT) LIKE ?)");String term="%"+search.trim().toLowerCase(Locale.ROOT)+"%";args.add(term);args.add(term);}
  if(lowStockOnly)sql.append(" AND b.quantity_on_hand <= b.minimum_quantity");
  sql.append(" ORDER BY (b.quantity_on_hand <= b.minimum_quantity) DESC,p.name LIMIT ?");args.add(limit);
  return jdbc.query(sql.toString(),(rs,row)->balanceView(
   rs.getObject("id",UUID.class),rs.getLong("product_no"),rs.getString("name"),rs.getString("unit"),
   rs.getBigDecimal("quantity_on_hand"),rs.getBigDecimal("minimum_quantity"),
   rs.getBigDecimal("average_unit_cost"),rs.getBigDecimal("inventory_value"),rs.getObject("updated_at",OffsetDateTime.class)
  ),args.toArray());
 }

 @Transactional
 public MovementView recordMovement(RecordMovementRequest request){
  ProductRow p=jdbc.query("SELECT id,name,stock_tracked FROM products WHERE id=? AND active=TRUE FOR UPDATE",
   rs->rs.next()?new ProductRow(rs.getObject("id",UUID.class),rs.getString("name"),rs.getBoolean("stock_tracked")):null,
   request.productId());
  if(p==null)throw PosException.notFound("Active product was not found.");
  if(!p.stockTracked())throw PosException.conflict("PRODUCT_NOT_STOCK_TRACKED","Enable stock tracking for this product before recording inventory movements.");

  BigDecimal delta=normalizeQuantity(request.quantityDelta());
  if(request.movementType()==MovementType.RECEIPT&&delta.signum()<0)throw PosException.badRequest("INVALID_MOVEMENT_DIRECTION","A receipt must increase stock.");
  if((request.movementType()==MovementType.CONSUMPTION||request.movementType()==MovementType.WASTE)&&delta.signum()>0)throw PosException.badRequest("INVALID_MOVEMENT_DIRECTION","Consumption and waste must decrease stock.");

  UUID movementReference=UUID.randomUUID();
  if(delta.signum()>0){
   BigDecimal unitCost=request.unitCost()==null?(request.movementType()==MovementType.ADJUSTMENT?currentAverageCost(p.id()):null):normalizeUnitCost(request.unitCost());
   if(unitCost==null)throw PosException.conflict("INVENTORY_COST_REQUIRED","A positive stock receipt needs a unit cost before inventory can be valued.");
   BigDecimal receiptValue=delta.multiply(unitCost).setScale(4,RoundingMode.HALF_UP);
   valuation.receive(p.id(),delta,receiptValue,request.movementType().name(),"MANUAL",movementReference,
       request.reason().trim(),CurrentActor.name());
  }else{
   if(request.unitCost()!=null)throw PosException.badRequest("UNEXPECTED_UNIT_COST","Unit cost is supplied only for positive inventory receipts or adjustments.");
   valuation.consumeManual(p.id(),delta.abs(),request.movementType().name(),"MANUAL",movementReference,
       request.reason().trim(),CurrentActor.name());
  }
  return getMovementByReference(movementReference);
 }

 @Transactional
 public BalanceView revalueStock(RevalueStockRequest request){
  String role=CurrentActor.role();
  if(!"OWNER".equals(role)&&!"MANAGER".equals(role))
   throw PosException.forbidden("Only the owner or a manager can value inventory.");
  ProductRow product=jdbc.query(
   "SELECT id,name,stock_tracked FROM products WHERE id=? AND active=TRUE FOR UPDATE",
   rs->rs.next()?new ProductRow(rs.getObject("id",UUID.class),rs.getString("name"),rs.getBoolean("stock_tracked")):null,
   request.productId());
  if(product==null)throw PosException.notFound("Active product was not found.");
  if(!product.stockTracked())throw PosException.conflict("PRODUCT_NOT_STOCK_TRACKED","Only stock-tracked products can be valued.");

  BigDecimal expected=normalizeNonNegative(request.expectedQuantity());
  BigDecimal totalValue=normalizeInventoryValue(request.totalInventoryValue());
  BalanceRow current=jdbc.query("""
   SELECT quantity_on_hand,average_unit_cost,inventory_value
   FROM inventory_balances WHERE product_id=? FOR UPDATE
   """,rs->rs.next()?new BalanceRow(rs.getBigDecimal("quantity_on_hand"),rs.getBigDecimal("average_unit_cost"),rs.getBigDecimal("inventory_value")):null,
   product.id());
  if(current==null)throw PosException.conflict("INVENTORY_BALANCE_MISSING","Inventory balance is missing for this product.");
  if(current.quantity().compareTo(expected)!=0)
   throw PosException.conflict("INVENTORY_QUANTITY_CHANGED","Stock quantity changed while this valuation was being prepared. Refresh and retry.");
  if(current.quantity().signum()==0&&totalValue.signum()!=0)
   throw PosException.badRequest("ZERO_STOCK_VALUE_REQUIRED","A zero-quantity balance must have zero inventory value.");
  BigDecimal nextAverage=current.quantity().signum()==0
   ?null:totalValue.divide(current.quantity(),6,RoundingMode.HALF_UP);

  int updated=jdbc.update("""
   UPDATE inventory_balances
   SET inventory_value=?,average_unit_cost=?,updated_at=now()
   WHERE product_id=? AND quantity_on_hand=?
   """,totalValue,nextAverage,product.id(),expected);
  if(updated!=1)throw PosException.conflict("INVENTORY_QUANTITY_CHANGED","Stock quantity changed while this valuation was being saved.");

  jdbc.update("""
   INSERT INTO inventory_valuation_events(
    id,product_id,quantity_snapshot,previous_inventory_value,next_inventory_value,
    previous_average_unit_cost,next_average_unit_cost,reason,created_by
   ) VALUES(?,?,?,?,?,?,?,?,?)
   """,UUID.randomUUID(),product.id(),current.quantity(),current.inventoryValue(),totalValue,
   current.averageUnitCost(),nextAverage,request.reason().trim(),CurrentActor.name());
  jdbc.update("""
   INSERT INTO audit_events(id,aggregate_type,aggregate_id,event_type,actor,reason,payload)
   VALUES(?,'PRODUCT',?,'INVENTORY_VALUATION_RECORDED',?,?,'{}'::jsonb)
   """,UUID.randomUUID(),product.id(),CurrentActor.name(),request.reason().trim());

  return jdbc.query("""
   SELECT p.id,p.product_no,p.name,p.unit,b.quantity_on_hand,b.minimum_quantity,
          b.average_unit_cost,b.inventory_value,b.updated_at
   FROM inventory_balances b JOIN products p ON p.id=b.product_id WHERE p.id=?
   """,rs->{if(!rs.next())return null;return balanceView(
    rs.getObject("id",UUID.class),rs.getLong("product_no"),rs.getString("name"),rs.getString("unit"),
    rs.getBigDecimal("quantity_on_hand"),rs.getBigDecimal("minimum_quantity"),
    rs.getBigDecimal("average_unit_cost"),rs.getBigDecimal("inventory_value"),rs.getObject("updated_at",OffsetDateTime.class)
   );},product.id());
 }

 @Transactional
 public BalanceView setMinimum(UUID productId,BigDecimal minimumQuantity){
  BigDecimal minimum=normalizeNonNegative(minimumQuantity);
  int changed=jdbc.update("""
   UPDATE inventory_balances b SET minimum_quantity=?,updated_at=now()
   FROM products p WHERE b.product_id=p.id AND p.id=? AND p.active=TRUE AND p.stock_tracked=TRUE
   """,minimum,productId);
  if(changed==0)throw PosException.notFound("Active stock-tracked product was not found.");
  return jdbc.query("""
   SELECT p.id,p.product_no,p.name,p.unit,b.quantity_on_hand,b.minimum_quantity,
          b.average_unit_cost,b.inventory_value,b.updated_at
   FROM inventory_balances b JOIN products p ON p.id=b.product_id WHERE p.id=?
   """,rs->{if(!rs.next())return null;return balanceView(
    rs.getObject("id",UUID.class),rs.getLong("product_no"),rs.getString("name"),rs.getString("unit"),
    rs.getBigDecimal("quantity_on_hand"),rs.getBigDecimal("minimum_quantity"),
    rs.getBigDecimal("average_unit_cost"),rs.getBigDecimal("inventory_value"),rs.getObject("updated_at",OffsetDateTime.class)
   );},productId);
 }

 @Transactional(readOnly=true)
 public List<MovementView> listMovements(UUID productId,int requestedLimit){
  int limit=Math.max(1,Math.min(requestedLimit,300));
  return jdbc.query("""
   SELECT m.id,m.product_id,p.name AS product_name,m.movement_type,m.quantity_delta,
          m.unit_cost_snapshot,m.cost_value,m.reason,m.created_by,m.created_at
   FROM inventory_movements m JOIN products p ON p.id=m.product_id
   WHERE m.product_id=? ORDER BY m.created_at DESC,m.id DESC LIMIT ?
   """,(rs,row)->movementView(rs),productId,limit);
 }

 private MovementView getMovementByReference(UUID referenceId){
  return jdbc.query("""
   SELECT m.id,m.product_id,p.name AS product_name,m.movement_type,m.quantity_delta,
          m.unit_cost_snapshot,m.cost_value,m.reason,m.created_by,m.created_at
   FROM inventory_movements m JOIN products p ON p.id=m.product_id
   WHERE m.reference_type='MANUAL' AND m.reference_id=?
   ORDER BY m.created_at DESC LIMIT 1
   """,rs->rs.next()?movementView(rs):null,referenceId);
 }

 private static MovementView movementView(java.sql.ResultSet rs) throws java.sql.SQLException{
  return new MovementView(
   rs.getObject("id",UUID.class),rs.getObject("product_id",UUID.class),rs.getString("product_name"),
   rs.getString("movement_type"),rs.getBigDecimal("quantity_delta"),
   rs.getBigDecimal("unit_cost_snapshot"),rs.getBigDecimal("cost_value"),rs.getString("reason"),
   rs.getString("created_by"),rs.getObject("created_at",OffsetDateTime.class)
  );
 }

 private static BalanceView balanceView(UUID id,long number,String name,String unit,BigDecimal quantity,
  BigDecimal minimum,BigDecimal averageCost,BigDecimal inventoryValue,OffsetDateTime updatedAt){
  boolean zeroQuantity=quantity.signum()==0;
  BigDecimal displayedAverageCost=zeroQuantity?null:averageCost;
  BigDecimal displayedInventoryValue=zeroQuantity&&inventoryValue==null
    ?BigDecimal.ZERO.setScale(4):inventoryValue;
  boolean valued=displayedInventoryValue!=null&&(zeroQuantity||averageCost!=null);
  return new BalanceView(id,number,name,unit,quantity,minimum,displayedAverageCost,displayedInventoryValue,valued,
    quantity.compareTo(minimum)<=0,updatedAt);
 }

 private BigDecimal currentAverageCost(UUID productId){
  return jdbc.query("SELECT CASE WHEN quantity_on_hand > 0 THEN average_unit_cost ELSE NULL END FROM inventory_balances WHERE product_id=?",
   rs->rs.next()?rs.getBigDecimal(1):null,productId);
 }
 private static BigDecimal normalizeQuantity(BigDecimal v){
  if(v==null||v.signum()==0||v.abs().compareTo(new BigDecimal("10000000"))>0||v.scale()>3||v.precision()>14)
   throw PosException.badRequest("INVALID_INVENTORY_QUANTITY","Quantity must be non-zero, in range, and have at most three decimal places.");
  return v.setScale(3);
 }
 private static BigDecimal normalizeUnitCost(BigDecimal v){
  if(v==null||v.signum()<=0||v.scale()>6||v.precision()>16)
   throw PosException.badRequest("INVALID_INVENTORY_UNIT_COST","Unit cost must be positive and have at most six decimal places.");
  return v.setScale(6,RoundingMode.UNNECESSARY);
 }
 private static BigDecimal normalizeInventoryValue(BigDecimal v){
  if(v==null||v.signum()<0||v.scale()>2||v.precision()>14)throw PosException.badRequest("INVALID_INVENTORY_VALUE","Inventory value must be non-negative and have at most two decimal places.");
  return v.setScale(2,RoundingMode.UNNECESSARY);
 }
 private static BigDecimal normalizeNonNegative(BigDecimal v){
  if(v==null||v.signum()<0||v.compareTo(new BigDecimal("10000000"))>0||v.scale()>3||v.precision()>14)
   throw PosException.badRequest("INVALID_MINIMUM_QUANTITY","Minimum quantity must be non-negative and have at most three decimal places.");
  return v.setScale(3);
 }
 private record ProductRow(UUID id,String name,boolean stockTracked){}
 private record BalanceRow(BigDecimal quantity,BigDecimal averageUnitCost,BigDecimal inventoryValue){}
}
