package example.workshop;

import com.wintercogs.resourceflow.storage.LocalResourceStore;
import com.wintercogs.resourceflow.logistics.Delivery;
import com.wintercogs.resourceflow.automation.KitController;
import com.wintercogs.resourceflow.automation.PulseGraph;
import java.util.List;
import java.util.Map;

/**
 * A standalone addon. Its chemistry, exact keys and recipes belong to the addon; no Minecraft or
 * BeyondDimensions types are needed. A planner could make the alternative selection ahead of time,
 * but this small, deterministic recipe can choose locally inside a single-owner transaction.
 */
public final class Workshop {
    record Key(String family, String name, int grade) {}
    static final Key WATER=new Key("fluid","water_mb",0), FILLED=new Key("item","water_bucket",0),
        EMPTY=new Key("item","bucket",0), ORE=new Key("item","ore",2),
        CATALYST=new Key("tool","catalyst",1), METAL=new Key("metal","ingot",2), SLAG=new Key("item","slag",0);

    static boolean smelt(LocalResourceStore<Key> stock) {
        return stock.transact(tx -> {
            if (tx.stored(CATALYST)<1 || tx.extract(ORE,2)!=2) return false;
            // Alternatives carry different quantities AND a concrete item remainder.
            if (tx.stored(WATER)>=1000) { if(tx.extract(WATER,1000)!=1000)return false; }
            else if(tx.extract(FILLED,1)!=1 || tx.insert(EMPTY,1)!=1) return false;
            return tx.insert(METAL,3)==3 && tx.insert(SLAG,1)==1;
        });
    }

    public static void main(String[] args) {
        var vat=new LocalResourceStore<Key>(2000,8);
        vat.insert(ORE,4,false);vat.insert(FILLED,1,false);vat.insert(WATER,1000,false);
        var recipe = new PulseGraph<String,LocalResourceStore<Key>>(Map.of("smelt",
            new PulseGraph.Node<>(List.of("smelt"), stock ->
                smelt(stock) ? PulseGraph.Decision.nextTick(0) : PulseGraph.Decision.waitHere())));
        var before=vat.snapshot();
        check(recipe.pulse("smelt",vat,8).stop()==PulseGraph.Stop.WAITING && before.equals(vat.snapshot()));
        vat.insert(CATALYST,1,false);vat.insert(SLAG,2000,false);before=vat.snapshot();
        check(recipe.pulse("smelt",vat,8).stop()==PulseGraph.Stop.WAITING && before.equals(vat.snapshot()));
        vat.extract(SLAG,2000,false);
        recipe.pulse("smelt",vat,8);recipe.pulse("smelt",vat,8);
        check(vat.amountOf(METAL)==6 && vat.amountOf(SLAG)==2 && vat.amountOf(EMPTY)==1 && vat.amountOf(CATALYST)==1);

        // One kit = three ingots plus one slag. No external destination can see a half-acquired kit.
        var cargo=new KitController<Key>(List.of());
        var receiver=new LocalResourceStore<Key>(2,2);
        cargo.work(()-> vat.transact(tx-> tx.extract(METAL,3)==3 && tx.extract(SLAG,1)==1)
                ? List.of(new Delivery.Lot<>(METAL,3),new Delivery.Lot<>(SLAG,1)) : List.of(),
            (key,n)->receiver.insert(key,n,false), 8);
        check(cargo.snapshot().equals(List.of(new Delivery.Lot<>(METAL,1))));
        check(vat.amountOf(METAL)==3 && receiver.amountOf(METAL)==2 && receiver.amountOf(SLAG)==1);
        System.out.println("standalone addon: seed, atomic rollback, two alternative inputs, two outputs, remainder and partial receipt OK");
    }
    static void check(boolean ok) { if(!ok)throw new AssertionError(); }
}
