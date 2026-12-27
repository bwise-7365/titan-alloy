package aji.slop.grades;

import aji.slop.Rule;
import aji.slop.rules.BareOperands;
import aji.slop.rules.BroadThrowsOrCatch;
import aji.slop.rules.CatchOnlyRethrows;
import aji.slop.rules.CatchReturnsDefault;
import aji.slop.rules.CatchWithoutCause;
import aji.slop.rules.ConsoleOutput;
import aji.slop.rules.DispatchLadder;
import aji.slop.rules.DocRestatesName;
import aji.slop.rules.DuplicateAcrossFiles;
import aji.slop.rules.DuplicateBlock;
import aji.slop.rules.EmptyCatch;
import aji.slop.rules.ErodedFunction;
import aji.slop.rules.IneffectiveTest;
import aji.slop.rules.LiteralOnlyRepetition;
import aji.slop.rules.LocalReturnedAtOnce;
import aji.slop.rules.MisplacedFunction;
import aji.slop.rules.NarrationComment;
import aji.slop.rules.NoBlankLines;
import aji.slop.rules.OrphanFile;
import aji.slop.rules.PackageQualifiedName;
import aji.slop.rules.PlaceholderRemark;
import aji.slop.rules.ProcessComment;
import aji.slop.rules.RedundantGuard;
import aji.slop.rules.RepeatedNamespaceName;
import aji.slop.rules.RepeatedOuterName;
import aji.slop.rules.RestatingComment;
import aji.slop.rules.SectionDecoration;
import aji.slop.rules.Stub;
import aji.slop.rules.ThinWrapper;
import aji.slop.rules.UnbracedBody;
import aji.slop.rules.UnusedFunctionOrImport;
import aji.slop.rules.WrappingCondition;

import java.util.List;

/**
 * The rules that are implemented, in the order of {@link aji.slop.Rules#table()}. A rule is one
 * class of {@code aji.slop.rules} that depends on no other rule, and this list is the one place
 * that names them all.
 */
public final class Rulebook {

    private Rulebook() {
    }

    private static final List<Rule> IMPLEMENTED = List.of(
            new ProcessComment(),
            new RestatingComment(),
            new NarrationComment(),
            new SectionDecoration(),
            new DocRestatesName(),
            new PlaceholderRemark(),
            new EmptyCatch(),
            new CatchWithoutCause(),
            new CatchReturnsDefault(),
            new CatchOnlyRethrows(),
            new BroadThrowsOrCatch(),
            new RedundantGuard(),
            new ThinWrapper(),
            new LocalReturnedAtOnce(),
            new DuplicateAcrossFiles(),
            new DuplicateBlock(),
            new LiteralOnlyRepetition(),
            new DispatchLadder(),
            new WrappingCondition(),
            new ErodedFunction(),
            new Stub(),
            new UnusedFunctionOrImport(),
            new OrphanFile(),
            new ConsoleOutput(),
            new IneffectiveTest(),
            new NoBlankLines(),
            new BareOperands(),
            new UnbracedBody(),
            new MisplacedFunction(),
            new RepeatedOuterName(),
            new PackageQualifiedName(),
            new RepeatedNamespaceName());

    public static List<Rule> implemented() {
        return IMPLEMENTED;
    }
}
