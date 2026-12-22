package pzbutter;

/** O3: a jump starts the burst; two empty looks, the cap or a busy player end it. Run with -ea. */
final class ArrivalBurstTest {
    private ArrivalBurstTest() {}

    static void run() {
        ArrivalBurst.reset();
        ArrivalBurst.sample(100, 100, false, 5, 0);
        assert ArrivalBurst.active : "first sight";
        ArrivalBurst.sample(100, 100, false, 0, 250);
        assert ArrivalBurst.active : "one empty look";
        ArrivalBurst.sample(101, 100, false, 3, 500);
        ArrivalBurst.sample(101, 100, false, 0, 750);
        assert ArrivalBurst.active : "work came back, so the count starts again";
        ArrivalBurst.sample(101, 100, false, 0, 1000);
        assert !ArrivalBurst.active;
        ArrivalBurst.sample(140, 100, false, 5, 1100);
        assert !ArrivalBurst.active : "39 tiles is walking";
        ArrivalBurst.sample(180, 100, false, 5, 1200);
        assert ArrivalBurst.active : "40 tiles";
        ArrivalBurst.sample(180, 100, true, 5, 1300);
        assert !ArrivalBurst.active : "busy";
        ArrivalBurst.sample(300, 100, false, 5, 2000);
        ArrivalBurst.sample(300, 100, false, 5, 2000 + ArrivalBurst.MAX_MS);
        assert !ArrivalBurst.active : "cap";
        ArrivalBurst.reset();
    }
}
