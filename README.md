# Cloud-Based Parallel Data Processing Service

This is our project for the Cloud and Distributed Systems course.
You upload a big table (CSV, JSON or Parquet), choose an analysis and how many workers should run it, and Spark does the work on AWS.
When the job finishes, the result shows up in the browser.
It all runs in eu-north-1.

## What it does

You can upload a file of up to 200 MB and ask for a quick summary of it: how many rows, the type of each column, how many values are missing, and the min and max.

If the data is messy, you can clean it first by dropping duplicates, dropping or filling nulls, filtering rows or renaming columns.
The cleaned copy is saved as a new dataset, so the original is still there.
Then pick one of four analyses: regression, K-Means, time aggregation or correlation.
Each one runs on 1, 2, 4 or 8 Spark executors.
We kept it to those four values because we wanted to compare run times as the cluster grows.
Finished jobs stay in a history page, where you can open a result or download it as CSV.

## How it is built

- web/ is the Flutter web app, hosted on Amplify.
- backend/ is a single Java 17 Lambda behind an API Gateway HTTP API.
    - We kept one function for all routes because it was easier than splitting it up.
    - It also does the passcode check and starts the Spark jobs, and it keeps its records in DynamoDB.
- spark-jobs/ has the Spark code, in Java, with a class for each task. It runs in an AWS Glue job.
- infra/ has the CloudFormation template and the deploy script.

*Uploads skip the Lambda and go straight from the browser to S3 with a temporary link.
*Each job writes its result to its own folder under results/ in the same bucket, and the app reads it back through the API.

** To build it you need JDK 17, Maven, the AWS CLI and Flutter. **

## Using it

- Enter the app by using passcode, then upload a file and press "View data summary".
- Clean the data in Prepare if you need to.
- Then go to Analyze, choose a task and press "Run job", and watch the Jobs page for the result.
- Glue takes one to three minutes just to start a job, so they won't feel fast.

## Limits

The passcode is a basic check, It is enough for a course project but it is not a user system.

Uploads stop at 200 MB, The taxi dataset we tested on is bigger (about 792 MB, 48.7 million rows), so we copied it into S3 from CloudShell and added its record to DynamoDB ourselves.

API Gateway gives up on a request after about 30 seconds Because of that, analyses always run as Glue jobs and the app keeps checking until they are done.