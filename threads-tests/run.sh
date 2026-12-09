#!/bin/sh
# Runs each test <times> times; a run that fails, hangs past <timeout> seconds or crashes is reported.
# usage: run.sh <exe> <times> <timeout-seconds> <threads> <rounds> test...
exe=$1
times=$2
limit=$3
threads=$4
rounds=$5
shift 5
status=0
for test in "$@"; do
    ok=0
    failed=0
    first=""
    i=0
    while [ $i -lt "$times" ]; do
        i=$((i + 1))
        output=$(timeout "$limit" "$exe" "$test" "$threads" "$rounds" 2>&1)
        code=$?
        if [ $code -eq 0 ] && echo "$output" | grep -q "^OK $test"; then
            ok=$((ok + 1))
            [ -z "$first" ] && first=$(echo "$output" | grep "^OK $test")
        else
            failed=$((failed + 1))
            echo "  $test run $i: exit $code: $(echo "$output" | tail -3 | tr '\n' ' ')"
        fi
    done
    echo "$test: $ok/$times passed  ($first)"
    [ $failed -gt 0 ] && status=1
done
exit $status
