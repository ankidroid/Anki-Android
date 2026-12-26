// SPDX-License-Identifier: AGPL-3.0-or-later
import anki.cards.Card;
import anki.scheduler.CardAnswer;
import java.io.PrintStream;
import java.util.List;
import net.ankiweb.rsdroid.Backend;
import net.ankiweb.rsdroid.testing.RustBackendLoader;

/** Drive the same generated Kotlin calls as AnkiDroid. Neither client sees the other's predictions. */
public class Review {
    private static String saved(Card card) {
        return String.join(" ", "" + card.getId(), "" + card.getInterval(), "" + card.getDue(),
                "" + card.getQueue(), "" + card.getReps(), "" + card.getMemoryState().getStability());
    }

    public static void main(String[] args) throws Exception {
        // The native test loader redirects stdout and stderr.
        var report = new PrintStream(args[0] + ".report");
        System.setOut(report);
        System.setErr(report);
        RustBackendLoader.ensureSetup();
        try (var backend = new Backend()) {
            backend.openCollection(args[0]);
            var grades = List.of(CardAnswer.Rating.GOOD, CardAnswer.Rating.HARD,
                    CardAnswer.Rating.EASY, CardAnswer.Rating.AGAIN);
            for (var grade : grades) {
                var tree = backend.deckTree(System.currentTimeMillis() / 1000);
                if (grade != CardAnswer.Rating.GOOD) Thread.sleep(1500);
                var queue = backend.getQueuedCards(1, false);
                if (queue.getReviewCount() != tree.getChildren(0).getReviewCount()) {
                    throw new AssertionError("deck picker and queue disagree");
                }
                if (queue.getCardsCount() == 0) break;
                var entry = queue.getCards(0);
                long id = entry.getCard().getId();
                long start = System.currentTimeMillis();
                var states = backend.getSchedulingStates(id);
                long shown = (start + System.currentTimeMillis()) / 2;
                if (!backend.describeNextStates(entry.getStates()).equals(backend.describeNextStates(states))) {
                    throw new AssertionError("queued and direct button intervals disagree");
                }
                var buttons = backend.describeNextStates(states);
                var next = switch (grade) {
                    case AGAIN -> states.getAgain();
                    case HARD -> states.getHard();
                    case GOOD -> states.getGood();
                    case EASY -> states.getEasy();
                    default -> throw new AssertionError(grade);
                };
                Thread.sleep(1800 + grade.getNumber() * 150L);
                long answered = System.currentTimeMillis();
                var answer = CardAnswer.newBuilder().setCardId(id).setRating(grade)
                        .setCurrentState(states.getCurrent()).setNewState(next)
                        .setAnsweredAtMillis(answered).setMillisecondsTaken((int) (answered - shown)).build();
                backend.answerCard(answer);
                var result = saved(backend.getCard(id));
                report.println("GRADE " + shown + " " + answered + " " + queue.getReviewCount()
                        + " " + result + " " + String.join("|", buttons));
                if (grade == CardAnswer.Rating.HARD) {
                    backend.undo();
                    var again = backend.getQueuedCards(1, false);
                    if (again.getCardsCount() == 0 || again.getCards(0).getCard().getId() != id) {
                        throw new AssertionError("undo did not restore the expected card");
                    }
                    backend.answerCard(answer);
                    if (!result.equals(saved(backend.getCard(id)))) {
                        throw new AssertionError("answer after undo changed the saved state");
                    }
                }
            }
            backend.closeCollection(false);
        }
    }
}
